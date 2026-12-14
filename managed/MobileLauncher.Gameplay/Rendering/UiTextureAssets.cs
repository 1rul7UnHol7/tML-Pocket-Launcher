using System;
using System.Collections.Generic;
using System.IO;
using Microsoft.Xna.Framework.Graphics;
using Newtonsoft.Json;
using ReLogic.Content;
using Terraria;

namespace MobileJoystick;

internal static class UiTextureAssets
{
    private const string Prefix = "MobileJoystick/Assets/";
    private static readonly Dictionary<string, Asset<Texture2D>> Textures = new(StringComparer.Ordinal);
    private static readonly string PcRoot = Environment.GetEnvironmentVariable("TML_DRAWN_CONTROL_ART");
    private static readonly Dictionary<string, string> PeFiles =
        JsonConvert.DeserializeObject<Dictionary<string, string>>(Environment.GetEnvironmentVariable("TML_PE_UI_ART") ?? "{}")
        ?? new(StringComparer.Ordinal);
    private static readonly string SourceFile = Environment.GetEnvironmentVariable("TML_CONTROL_TEXTURE_SOURCE_PATH");
    internal static readonly bool HasMobileTextures = PeFiles.Count != 0;
    internal static bool UseMobileTextures { get; private set; } = HasMobileTextures &&
        Environment.GetEnvironmentVariable("TML_CONTROL_TEXTURE_SOURCE") == "pe";
    private static readonly Dictionary<string, string> Paths = new(StringComparer.Ordinal);
    private static readonly Dictionary<string, bool> AssetExists = new(StringComparer.Ordinal);
    // Prepared once before CoreCLR startup; caching avoids per-frame Directory.Exists() stat() syscalls.
    private static readonly bool HasPcTextures = !string.IsNullOrEmpty(PcRoot) && Directory.Exists(PcRoot);
    internal static bool Available => UseMobileTextures ? HasMobileTextures : HasPcTextures;

    internal static Stream Open(string name)
    {
        var assembly = typeof(UiTextureAssets).Assembly;
        return assembly.GetManifestResourceStream(name) ?? assembly.GetManifestResourceStream(name.Replace('/', '\\'));
    }

    internal static string ReadText(string name)
    {
        using var reader = new StreamReader(Open(name) ?? throw new FileNotFoundException(name));
        return reader.ReadToEnd();
    }

    internal static void SelectTextureSource(bool mobile)
    {
        if (mobile == UseMobileTextures || (mobile && !HasMobileTextures)) return;
        string temporary = SourceFile + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try {
            File.WriteAllText(temporary, mobile ? "pe" : "drawn");
            File.Move(temporary, SourceFile, true);
        }
        finally { if (File.Exists(temporary)) File.Delete(temporary); }

        UseMobileTextures = mobile;
        PeRadialMotion.Clear();
        Paths.Clear();
        AssetExists.Clear();
        // GPU assets are keyed by the resolved filename. Keep both sets until unload
        // so changing the source during a SpriteBatch cannot dispose queued sprites.
        DefaultControlTextures.RefreshArtwork();
    }

    private static string Resolve(string path)
    {
        var name = path.StartsWith(Prefix, StringComparison.Ordinal) ? path[Prefix.Length..] : path;
        if (Paths.TryGetValue(name, out var cached)) return cached;
        if (!UseMobileTextures) return Paths[name] = Path.Combine(PcRoot, name + ".rawimg");
        // PE stores the pause screen, settings, and player/world cards in MobileMenu.
        var key = name.StartsWith("MenuChrome/", StringComparison.Ordinal)
            ? "MobileMenu/" + name["MenuChrome/".Length..] : name;
        return Paths[name] = PeFiles.GetValueOrDefault(key);
    }

    internal static bool HasAsset(string path)
    {
        if (!Available) return false;
        if (AssetExists.TryGetValue(path, out bool exists)) return exists;
        return AssetExists[path] = File.Exists(Resolve(path));
    }

    internal static Texture2D EmbeddedIcon(string name)
    {
        string path = "Assets/" + name + ".png";
        if (!Textures.TryGetValue(path, out var asset)) {
            using var stream = Open(path) ?? throw new FileNotFoundException(path);
            Textures[path] = asset = Main.Assets.CreateUntracked<Texture2D>(stream, ".png", AssetRequestMode.ImmediateLoad);
        }
        return asset.Value;
    }

    internal static Asset<Texture2D> Request(string path, AssetRequestMode mode = AssetRequestMode.ImmediateLoad)
    {
        var name = Resolve(path) ?? PeFiles["MobileMenu/Missing"];
        if (Textures.TryGetValue(name, out var asset)) return asset;
        using var stream = File.OpenRead(name);
        return Textures[name] = Main.Assets.CreateUntracked<Texture2D>(stream, ".rawimg", mode);
    }

    internal static void Unload()
    {
        foreach (var asset in Textures.Values) asset.Dispose();
        Textures.Clear();
        Paths.Clear();
        AssetExists.Clear();
    }
}
