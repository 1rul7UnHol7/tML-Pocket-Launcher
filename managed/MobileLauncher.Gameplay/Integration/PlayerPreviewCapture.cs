using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameContent.UI.Elements;
using Terraria.ID;
using Terraria.IO;
using Terraria.ModLoader;
using static MobileJoystick.PlayerPreviewStorage;

namespace MobileJoystick;

internal sealed class PlayerPreviewCapture
{
    private static readonly FieldInfo DamageDataField =
        typeof(Player).GetField("damageData", BindingFlags.Instance | BindingFlags.NonPublic);
    private static readonly FieldInfo PlayerLoaderPlayersField =
        typeof(PlayerLoader).GetField("players", BindingFlags.Static | BindingFlags.NonPublic);

    private readonly Player player;
    private readonly Item[][] banks;
    private readonly Dictionary<int, string> textures = new();
    private static readonly (string Key, int Type)[] Menu = {
        ("heart", -1), ("mana", -2), ("pig", ItemID.PiggyBank), ("safe", ItemID.Safe),
        ("void", ItemID.VoidLens), ("forge", ItemID.DefendersForge)
    };
    private int menuIndex, bank, slot, pixels;
    private bool rendered;
    internal Snapshot Result { get; private set; }
    internal Dictionary<string, Picture> Pictures { get; } = new();

    internal PlayerPreviewCapture(PlayerFileData file, Stamp stamp, string setBonus)
    {
        player = file.Player;
        banks = [player.inventory, player.bank.item, player.bank2.item, player.bank4.item, player.bank3.item,
            player.armor, player.dye, player.miscEquips, player.miscDyes];
        Result = new Snapshot(player.name, player.statLifeMax, player.statManaMax, player.difficulty,
            (long)file.GetPlayTime().TotalSeconds, stamp.Modified, stamp.TplrModified, stamp.PlrHash,
            stamp.TplrHash, "", new(), new(), new(), setBonus: Limit(setBonus, 4096),
            language: Terraria.Localization.Language.ActiveCulture.Name);
    }

    internal bool Step(GameTime time)
    {
        if (!rendered) {
            // A busy batch/render target or an incompatible FNA private field must never
            // prevent a text snapshot. The launcher has a separate offline portrait path.
            rendered = true;
            try {
                if (time == null || Main.spriteBatch == null || Begun(Main.spriteBatch) ||
                    Main.instance.GraphicsDevice.GetRenderTargetsNoAllocEXT(null) != 0) return false;
                var picture = Portrait(time, out var visibleWing);
                Result = Result with { portrait = picture, visibleWing = visibleWing };
            }
            catch (Exception e) { MobileControlsSession.Logger.Warn("Could not draw character preview", e); }
            return false;
        }
        // Bound work per frame: loading an unseen mod texture may block the GPU.
        long started = Stopwatch.GetTimestamp();
        for (int count = 0; count < 10; count++) {
            if (menuIndex < Menu.Length) {
                var (key, type) = Menu[menuIndex++];
                if (type > 0) Result.labels[key] = Lang.GetItemNameValue(type);
                Result.icons[key] = Icon(type);
            } else {
                while (bank < banks.Length && slot >= Math.Min(bank == 0 ? 58 : 40, banks[bank].Length)) {
                    bank++; slot = 0;
                }
                if (bank >= banks.Length) return true;
                int index = slot++;
                Item item = banks[bank][index];
                if (item == null || item.IsAir) { count--; continue; }
                string mod = item.ModItem?.Mod?.DisplayNameClean ?? "Terraria";
                string name = item.Name, tip = "";
                try { name = item.AffixName(); tip = CanEvaluateLiveTooltip() ? Tooltip(item.Clone()) : ""; } catch { /* use base tooltip below */ }
                if (string.IsNullOrWhiteSpace(tip) || tip.Contains("{0")) {
                    try {
                        var resolved = PlayerPreviewCatalog.BaseTooltip(item);
                        if (!string.IsNullOrWhiteSpace(resolved) && (string.IsNullOrWhiteSpace(tip) || !resolved.Contains("{0"))) tip = resolved;
                    } catch { /* A mod may have detached its localization data. */ }
                }
                bool hidden = bank == 5 && index is >= 3 and < 10 && index < player.hideVisibleAccessory.Length && player.hideVisibleAccessory[index];
                Result.items.Add(new Slot(bank, index, item.type, item.stack, item.prefix, Limit(name, 192), Limit(mod, 128), Limit(tip, 2048), Icon(item.type), item.wingSlot > 0, hidden, item.defense));
            }
            if (Stopwatch.GetElapsedTime(started).TotalMilliseconds >= 2) break;
        }
        return false;
    }

    private bool CanEvaluateLiveTooltip()
    {
        var local = Main.LocalPlayer;
        if (local == null) return false;
        int loaderModPlayers = (PlayerLoaderPlayersField?.GetValue(null) as ICollection)?.Count ?? 0;
        int expectedModPlayers = Math.Max(player.ModPlayers.Length, loaderModPlayers);
        if (local.ModPlayers.Length < expectedModPlayers) return false;
        if (DamageDataField?.GetValue(local) is Array damageData && damageData.Length < DamageClassLoader.DamageClassCount)
            return false;
        return true;
    }

    private static string Limit(string value, int count) => value == null ? "" : value.Length <= count ? value : value[..count];

    private static string Tooltip(Item item)
    {
        int size = 40 + (item.ToolTip?.Lines ?? 0), count = 1, logo = -1, research = -1;
        string[] text = new string[size], names = new string[size];
        bool[] modifier = new bool[size], bad = new bool[size];
        Main.MouseText_DrawItemTooltip_GetLinesInfo(item, ref logo, ref research, item.knockBack,
            ref count, text, modifier, bad, names, out int prefixIndex);
        var lines = ItemLoader.ModifyTooltips(item, ref count, names, ref text, ref modifier, ref bad, ref logo, out _, prefixIndex);
        var result = new StringBuilder();
        foreach (var line in lines) {
            if (line.Name is "ItemName" or "OneDropLogo" or "SetBonus" || string.IsNullOrWhiteSpace(line.Text)) continue;
            result.AppendLine(line.Text);
            if (result.Length >= 2048) break;
        }
        return result.ToString().Trim();
    }

    private string Icon(int type)
    {
        if (textures.TryGetValue(type, out string key)) return key;
        try {
            if (type > 0) Main.instance.LoadItem(type);
            var tex = type switch { -1 => TextureAssets.Heart.Value, -2 => TextureAssets.Mana.Value, _ => TextureAssets.Item[type].Value };
            var animation = type > 0 && type < Main.itemAnimations.Length ? Main.itemAnimations[type] : null;
            var area = animation?.GetFrame(tex) ?? tex.Frame();
            if (animation == null && type > 0 && type < ItemID.Sets.IsFood.Length && ItemID.Sets.IsFood[type] && tex.Height % 3 == 0)
                area.Height = tex.Height / 3;
            // An unregistered custom strip is safer left to the offline frame resolver.
            if (area.Width is > 0 and <= 512 && area.Height is > 0 and <= 512 && area.Height <= area.Width * 6 && pixels < 4_000_000) {
                var rgba = new Color[area.Width * area.Height];
                tex.GetData(0, area, rgba, 0, rgba.Length);
                key = Store(area.Width, area.Height, rgba, false);
                if (key.Length == 0 && animation is Terraria.DataStructures.DrawAnimationVertical && area.Y > 0) {
                    area.Y = 0;
                    tex.GetData(0, area, rgba, 0, rgba.Length);
                    key = Store(area.Width, area.Height, rgba, false);
                }
            }
        } catch { /* Skip this icon rather than dropping the inventory or blocking the menu. */ }
        return textures[type] = key ?? "";
    }

    private string Store(int w, int h, Color[] rgba, bool portrait)
    {
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (rgba[y * w + x].A == 0) continue;
            minX = Math.Min(minX, x); minY = Math.Min(minY, y);
            maxX = Math.Max(maxX, x); maxY = Math.Max(maxY, y);
        }
        if (maxX < 0) return "";
        int width = maxX - minX + 1, height = maxY - minY + 1;
        var data = new Color[width * height];
        for (int y = 0; y < height; y++) Array.Copy(rgba, (y + minY) * w + minX, data, y * width, width);
        string digest = Convert.ToHexStringLower(SHA256.HashData(MemoryMarshal.AsBytes(data.AsSpan())));
        string path = $"{(portrait ? "p" : "i")}_{width}_{digest[..24]}.png";
        if (Pictures.TryAdd(path, new Picture(width, height, data))) pixels += data.Length;
        return path;
    }

    [UnsafeAccessor(UnsafeAccessorKind.Field, Name = "beginCalled")]
    private static extern ref bool Begun(SpriteBatch batch);

    [UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_player")]
    private static extern ref Player VisualClone(UICharacter preview);

    private string Portrait(GameTime time, out int visibleWing)
    {
        const int side = 384;
        var batch = Main.spriteBatch;
        var device = batch.GraphicsDevice;
        var viewport = device.Viewport;
        var clip = device.ScissorRectangle;
        var rasterizer = device.RasterizerState;
        var depth = device.DepthStencilState;
        var blend = device.BlendState;
        var textures = new Texture[4];
        var samplers = new SamplerState[4];
        for (int i = 0; i < 4; i++) { textures[i] = device.Textures[i]; samplers[i] = device.SamplerStates[i]; }
        using var target = new RenderTarget2D(device, side, side, false, SurfaceFormat.Color, DepthFormat.None, 0, RenderTargetUsage.PreserveContents);
        try {
            device.SetRenderTarget(target);
            device.Clear(Color.Transparent);
            // Use the exact selection-screen renderer on a visual clone, not the saved player.
            // Overscan both sides; crop transparent margins only after all modded layers draw.
            var preview = new UICharacter(player, false, false, 1f / Main.UIScale, true);
            preview.SetAnimated(false);
            preview.Width.Set(side / Main.UIScale, 0);
            preview.Height.Set(side / Main.UIScale, 0);
            preview.Recalculate();
            preview.Update(time);
            var pose = VisualClone(preview);
            if (ReferenceEquals(pose, player)) throw new InvalidOperationException("Expected preview clone");
            pose.velocity = Vector2.Zero;
            pose.wingFrame = 0;
            visibleWing = pose.wings;
            batch.Begin(SpriteSortMode.Immediate, BlendState.AlphaBlend, SamplerState.PointClamp,
                DepthStencilState.None, RasterizerState.CullNone, null, Main.UIScaleMatrix);
            preview.Draw(batch);
        } finally {
            try { if (Begun(batch)) batch.End(); }
            finally {
                device.SetRenderTarget(null);
                device.Viewport = viewport;
                device.ScissorRectangle = clip;
                device.RasterizerState = rasterizer;
                device.DepthStencilState = depth;
                device.BlendState = blend;
                for (int i = 0; i < 4; i++) { device.Textures[i] = textures[i]; device.SamplerStates[i] = samplers[i]; }
                (AppContext.GetData("MobileLauncher.InvalidateSpriteBatchCache") as Action)?.Invoke();
            }
        }
        var data = new Color[side * side];
        target.GetData(data);
        return Store(side, side, data, true);
    }
}
