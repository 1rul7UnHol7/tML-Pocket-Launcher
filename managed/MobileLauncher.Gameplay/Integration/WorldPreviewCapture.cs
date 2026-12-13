using System;
using System.Buffers.Binary;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using Terraria;
using Terraria.IO;
using Terraria.Map;

namespace MobileJoystick;

// Capture after the local world write and before OnWorldUnload. Do not reveal, swap or
// save Main.Map: map options (including mod frames/paints) are evaluated on temporary tiles.
internal static class WorldPreviewCapture
{
    private const int Block = 512;

    // Never leave a save worker waiting indefinitely when Android suspends rendering.
    // If a queued batch has not started, invalidate it before the world can unload.
    private static void OnGameThread(Action capture)
    {
        if (Program.IsMainThread) { capture(); return; }
        var gate = new object();
        bool abandoned = false;
        var task = Main.RunOnMainThread(() => {
            lock (gate) {
                if (!abandoned) capture();
            }
        });
        if (!task.Wait(TimeSpan.FromSeconds(3))) {
            lock (gate) abandoned = true;
            throw new TimeoutException("Map capture interrupted");
        }
    }

    // Match WorldPreviews.fingerprint, including the optional mod sidecar.
    private static byte[] Fingerprint(string path)
    {
        using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var buffer = new byte[65536];
        foreach (string file in new[] { path, Path.ChangeExtension(path, ".twld") }) {
            if (file != path && !File.Exists(file)) continue;
            if ((File.GetAttributes(file) & FileAttributes.ReparsePoint) != 0) throw new IOException();
            using var input = File.OpenRead(file);
            long size = input.Length;
            if (size is <= 0 or > (512L << 20)) throw new InvalidDataException();
            digest.AppendData(Encoding.ASCII.GetBytes(size.ToString(CultureInfo.InvariantCulture) + ":"));
            int n;
            while ((n = input.Read(buffer)) > 0) digest.AppendData(buffer, 0, n);
            if (input.Position != size) throw new IOException();
        }
        return digest.GetHashAndReset();
    }

    private static int Position(string name) => (ushort)typeof(MapHelper)
        .GetField(name, BindingFlags.NonPublic | BindingFlags.Static).GetValue(null);

    internal static void Publish(WorldFileData world)
    {
        string path = Path.GetFullPath(world.Path);
        string folder = Path.GetDirectoryName(path);
        if (!string.Equals(Path.GetFileName(folder), "Worlds", StringComparison.OrdinalIgnoreCase) ||
            !path.EndsWith(".wld", StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException();
        var dir = Directory.CreateDirectory(Path.Combine(Path.GetDirectoryName(folder), ".world-previews"));
        if ((dir.Attributes & FileAttributes.ReparsePoint) != 0) throw new IOException();
        int width = Main.maxTilesX, height = Main.maxTilesY;
        if (width <= 0 || height <= 0 || (long)width * height > 40_000_000 || Main.Map == null)
            throw new InvalidDataException();
        int dirt = Position("dirtPosition"), rock = Position("rockPosition");
        byte[] key = Fingerprint(path);
        var pixels = new byte[Block * Block * 3];
        var snow = new bool[(Block + 66) * (Block + 66)];
        PlayerPreviewStorage.Atomic(Path.Combine(dir.FullName, Path.GetFileName(path) + ".gz"), output => {
            using var gzip = new GZipStream(output, CompressionLevel.Fastest, true);
            gzip.Write("WMP1"u8);
            gzip.Write(key);
            Span<byte> dimensions = stackalloc byte[8];
            BinaryPrimitives.WriteInt32BigEndian(dimensions, width);
            BinaryPrimitives.WriteInt32BigEndian(dimensions[4..], height);
            gzip.Write(dimensions);
            for (int x = 0; x < width; x += Block) for (int y = 0; y < height; y += Block) {
                int w = Math.Min(Block, width - x), h = Math.Min(Block, height - y);
                // The quit worker handles compression. Keep mod callbacks on the game thread,
                // in bounded batches so that the saving screen can still draw between them.
                void Capture() {
                    if (Main.ActiveWorldFileData != world || Main.maxTilesX != width || Main.maxTilesY != height)
                        throw new InvalidOperationException("World changed during preview");
                    Render(x, y, w, h, dirt, rock, pixels, snow);
                }
                OnGameThread(Capture);
                gzip.Write(pixels, 0, w * h * 3);
            }
            if (!key.AsSpan().SequenceEqual(Fingerprint(path))) throw new IOException("World changed during preview");
        });
    }

    // MapHelper normally samples the player's explored neighbours to choose an icy cave
    // backdrop. Sample the same grid against real snow/ice instead, including across blocks.
    private static void Render(int left, int top, int w, int h, int dirt, int rock, byte[] rgb, bool[] snow)
    {
        int stride = h + 66;
        bool hasSnow = false;
        if (top + h > Main.worldSurface && top < Main.UnderworldLayer) {
            for (int i = 0; i < w + 66; i++) for (int j = 0; j < stride; j++) {
                int x = left + i - 36, y = top + j - 36;
                bool icy = false;
                if ((uint)x < Main.maxTilesX && (uint)y < Main.maxTilesY) {
                    var t = Main.tile[x, y];
                    icy = t.HasTile && !t.IsTileInvisible && t.TileType is 147 or 161 or 162 or 163 or 164 or 200;
                }
                snow[i * stride + j] = icy;
                hasSnow |= icy;
            }
        }
        bool NearSnow(int column, int row) {
            if (hasSnow)
                for (int i = column; i <= column + 60; i += 10)
                    for (int j = row; j <= row + 60; j += 10)
                        if (snow[i * stride + j]) return true;
            return false;
        }
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            int x = left + i, y = top + j;
            var t = Main.tile[x, y];
            bool cavity = !t.HasTile && t.WallType == 0 && t.LiquidAmount <= 32 &&
                y >= Main.worldSurface && y < Main.UnderworldLayer;
            var tile = cavity ? MapTile.Create((ushort)(y < Main.rockLayer ? dirt : rock), 255, 0)
                : MapHelper.CreateMapTile(x, y, 255);
            if ((tile.Type >= dirt && tile.Type < dirt + 256) || (tile.Type >= rock && tile.Type < rock + 256))
                tile.Type = (ushort)((y < Main.rockLayer ? dirt : rock) + (NearSnow(i, j) ? 255 : 0));
            var c = MapHelper.GetMapTileXnaColor(ref tile);
            int k = (j * w + i) * 3;
            rgb[k] = c.R; rgb[k + 1] = c.G; rgb[k + 2] = c.B;
        }
    }
}
