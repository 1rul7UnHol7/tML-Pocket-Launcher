using System;
using System.Collections.Generic;
using System.IO;
using Microsoft.Xna.Framework.Graphics;
using Newtonsoft.Json;
using ReLogic.Content;
using Terraria;

namespace MobileJoystick;

internal enum UiTextureSource { Pc, Pe, Calamity, Fargo, Compact }

internal static class UiTextureAssets
{
    private const string Prefix = "MobileJoystick/Assets/";
    private static readonly Dictionary<string, Asset<Texture2D>> Textures = new(StringComparer.Ordinal);
    private static readonly string PcRoot = Environment.GetEnvironmentVariable("TML_DRAWN_CONTROL_ART");
    private static readonly string FargoRoot = Environment.GetEnvironmentVariable("TML_FARGO_CONTROL_ART");
    private static readonly string CalamityRoot = Environment.GetEnvironmentVariable("TML_CALAMITY_CONTROL_ART");
    private static readonly Dictionary<string, string> PeFiles =
        JsonConvert.DeserializeObject<Dictionary<string, string>>(Environment.GetEnvironmentVariable("TML_PE_UI_ART") ?? "{}")
        ?? new(StringComparer.Ordinal);
    private static readonly string SourceFile = Environment.GetEnvironmentVariable("TML_CONTROL_TEXTURE_SOURCE_PATH");
    internal static readonly bool HasMobileTextures = PeFiles.Count != 0;
    private static readonly bool HasFargoTextures = Directory.Exists(FargoRoot);
    internal static readonly bool HasCalamityTextures = Directory.Exists(CalamityRoot);
    // Prepared once before CoreCLR startup; caching avoids per-frame Directory.Exists() stat() syscalls.
    private static readonly bool HasPcTextures = !string.IsNullOrEmpty(PcRoot) && Directory.Exists(PcRoot);
    internal static UiTextureSource Source { get; private set; } = Environment.GetEnvironmentVariable("TML_CONTROL_TEXTURE_SOURCE") switch {
        "compact" when HasPcTextures => UiTextureSource.Compact,
        "pe" when HasMobileTextures => UiTextureSource.Pe,
        "fargo" when HasFargoTextures => UiTextureSource.Fargo,
        "calamity" when HasCalamityTextures => UiTextureSource.Calamity,
        _ => UiTextureSource.Pc
    };
    internal static bool UseMobileTextures => Source == UiTextureSource.Pe;
    internal static bool UseOrnateTextures => Source is UiTextureSource.Calamity or UiTextureSource.Fargo;
    private static readonly Dictionary<string, string> Paths = new(StringComparer.Ordinal);
    private static readonly Dictionary<string, bool> AssetExists = new(StringComparer.Ordinal);
    internal static bool Available => Source != UiTextureSource.Pc || HasPcTextures;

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

    internal static bool CanSelect(UiTextureSource source) => source switch {
        UiTextureSource.Pc or UiTextureSource.Compact => HasPcTextures,
        UiTextureSource.Pe => HasMobileTextures,
        UiTextureSource.Calamity => HasCalamityTextures,
        UiTextureSource.Fargo => HasFargoTextures,
        _ => false
    };

    internal static void SelectTextureSource(UiTextureSource source)
    {
        if (source == Source || !CanSelect(source)) return;
        string temporary = SourceFile + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try {
            File.WriteAllText(temporary, source switch {
                UiTextureSource.Pe => "pe", UiTextureSource.Calamity => "calamity",
                UiTextureSource.Fargo => "fargo", UiTextureSource.Compact => "compact", _ => "drawn"
            });
            File.Move(temporary, SourceFile, true);
        }
        finally { if (File.Exists(temporary)) File.Delete(temporary); }

        Source = source;
        RadialMotion.Clear();
        Paths.Clear();
        AssetExists.Clear();
        // GPU assets are keyed by the resolved filename. Keep loaded sets until unload
        // so changing the source during a SpriteBatch cannot dispose queued sprites.
        DefaultControlTextures.RefreshArtwork();
    }

    private static string Resolve(string path)
    {
        var name = path.StartsWith(Prefix, StringComparison.Ordinal) ? path[Prefix.Length..] : path;
        if (Paths.TryGetValue(name, out var cached)) return cached;
        if (!UseMobileTextures) {
            var root = Source switch {
                UiTextureSource.Fargo => FargoRoot,
                UiTextureSource.Calamity => CalamityRoot,
                _ => PcRoot
            };
            return Paths[name] = Path.Combine(root, name + ".rawimg");
        }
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

    // Use the same premultiplied pixels as the GPU, without a texture readback.
    internal static Stream OpenDrawing(string path) => HasAsset(path) ? File.OpenRead(Resolve(path)) : null;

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
        ResourcePackUi.Clear();
        foreach (var asset in Textures.Values) asset.Dispose();
        Textures.Clear();
        Paths.Clear();
        AssetExists.Clear();
    }
}
