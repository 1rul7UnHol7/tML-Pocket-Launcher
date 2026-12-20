using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria;
using Terraria.GameContent;

namespace MobileJoystick;

internal static class ResourcePackUi
{
    // The repository replaces Value and Source in place when packs change. Only
    // retain its handles, never the GPU textures or the result of a source check.
    private static readonly Dictionary<string, Asset<Texture2D>> Assets = new(StringComparer.Ordinal);

    internal static void Clear() => Assets.Clear();

    private static Asset<Texture2D> Request(string path)
    {
        if (!Assets.TryGetValue(path, out var asset))
            Assets[path] = asset = Main.Assets.Request<Texture2D>(path, AssetRequestMode.ImmediateLoad);
        return asset;
    }

    // ResourcePack.GetContentSource attaches this validator to both zip and
    // directory packs. Rejected images resolve to the unvalidated base source.
    internal static Texture2D FromPack(Asset<Texture2D> asset) =>
        asset is { IsLoaded: true, IsDisposed: false, Source.ContentValidator: VanillaContentValidator }
            ? asset.Value : null;

    internal static Texture2D FromPack(string path) => FromPack(Request(path));

    private static Asset<Texture2D> Background => Request("Images/UI/PanelBackground");
    private static Asset<Texture2D> Border => Request("Images/UI/PanelBorder");
    internal static bool HasPanel => FromPack(Background) != null || FromPack(Border) != null;

    internal static bool TryDrawPanel(SpriteBatch batch, string name, Rectangle bounds, Color tint, float scale)
    {
        // IngameOptions uses Utils.DrawInvBG, including for its inner sections.
        if (name is "Panel" or "CreationRow" && FromPack(TextureAssets.InventoryBack13) is { } inventory)
        {
            Color shade = name == "Panel" ? new Color(33, 15, 91) * .685f : new Color(63, 65, 151) * .785f;
            MobileMenuFrame.DrawTexture(batch, inventory, bounds, shade.MultiplyRGBA(tint), scale, 10);
            return true;
        }

        if (!HasPanel) return false;

        // Match UIPanel's two 28x28 layers, including the stock counterpart
        // when a pack supplies just one layer. Mobile frame corners can be 20px.
        bool selected = name is "SelectionSelected" or "CreationOptionSelected" or "SwitchOn" or "PreviewSelected" or "ToggleOff";
        Color fill = name switch
        {
            "Panel" or "MultiplayerPanel" or "CreationPopup" => new Color(33, 43, 79) * .8f,
            "Title" or "MultiplayerTitle" => new Color(73, 94, 171),
            _ when selected => new Color(73, 94, 171),
            _ => new Color(63, 82, 151) * .7f
        };
        Color edge = selected ? Color.Gold : name == "SelectionNormal" ? new Color(89, 116, 213) * .7f : Color.Black;
        MobileMenuFrame.DrawTexture(batch, Background.Value, bounds, fill.MultiplyRGBA(tint), scale, 12);
        MobileMenuFrame.DrawTexture(batch, Border.Value, bounds, edge.MultiplyRGBA(tint), scale, 12);
        return true;
    }
}
