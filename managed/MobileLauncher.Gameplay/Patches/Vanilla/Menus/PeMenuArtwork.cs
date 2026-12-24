using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Mono.Cecil;
using MonoMod.Cil;
using ReLogic.Content;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.GameContent.UI.States;

namespace MobileJoystick;

// Stock tML screens (mods, loading, world creation) bypass the mobile menu renderer.
// Swap only their stock drawing layers. Never mutate shared assets or UI element state.
internal sealed class PeMenuArtwork : MobileSystem
{
    private Asset<Texture2D> background, border, track, handle, option, nameField;
    private UIPanel painted;
    private static bool Active => UiTextureAssets.UseMobileTextures && Main.gameMenu;

    public override void Load()
    {
        if (Main.dedServ || !UiTextureAssets.HasMobileTextures) return;
        On_UIPanel.DrawPanel += Panel;
        On_UIScrollbar.DrawBar += Scrollbar;
        On_Utils.DrawSplicedPanel += WorldOption;
        try { IL_UIWorldCreationPreview.DrawSelf += WorldPreview; }
        catch (Exception error) { MobileControlsSession.Logger.Warn("World preview artwork unavailable", error); }
    }

    public override void Unload()
    {
        if (Main.dedServ || !UiTextureAssets.HasMobileTextures) return;
        On_UIPanel.DrawPanel -= Panel;
        On_UIScrollbar.DrawBar -= Scrollbar;
        On_Utils.DrawSplicedPanel -= WorldOption;
        IL_UIWorldCreationPreview.DrawSelf -= WorldPreview;
    }

    private static bool Stock(Texture2D texture, ref Asset<Texture2D> asset, string path) =>
        texture == (asset ??= Main.Assets.Request<Texture2D>(path)).Value && ResourcePackUi.FromPack(asset) == null;

    private void Panel(On_UIPanel.orig_DrawPanel orig, UIPanel panel, SpriteBatch batch, Texture2D texture, Color color)
    {
        if (Active && painted == panel && Stock(texture, ref border, "Images/UI/PanelBorder")) {
            painted = null; // The PE frame already includes the border.
            return;
        }
        painted = null;
        if (!Active || color.A == 0 || !Stock(texture, ref background, "Images/UI/PanelBackground") || ResourcePackUi.HasPanel) {
            orig(panel, batch, texture, color);
            return;
        }
        var bounds = panel.GetDimensions().ToRectangle();
        if (bounds.Width <= 0 || bounds.Height <= 0) return;
        bool row = bounds.Height <= 76;
        string face = row ? (panel.IsMouseHovering ? "CreationOptionSelected" : "MultiplayerButton") : "Panel";
        // Keep the original opacity and a hint of the status/selection tint.
        var tint = Color.Lerp(Color.White * (color.A / 255f), color, .28f);
        MobileMenuFrame.DrawTexture(batch, MobileMenuFrame.MenuTexture(face), bounds, tint, 1f, row ? 8 : 12);
        painted = panel;
    }

    private void Scrollbar(On_UIScrollbar.orig_DrawBar orig, UIScrollbar scrollbar, SpriteBatch batch,
        Texture2D texture, Rectangle bounds, Color color)
    {
        if (Active && bounds.Width > 0 && bounds.Height > 0) {
            string face = Stock(texture, ref track, "Images/UI/Scrollbar") ? "EmotePanel"
                : Stock(texture, ref handle, "Images/UI/ScrollbarInner") ? "EmoteHeader" : null;
            if (face != null) {
                MobileMenuFrame.DrawTexture(batch, MobileHudArtwork.Texture(face), bounds, color, 1f, 5);
                return;
            }
        }
        orig(scrollbar, batch, texture, bounds, color);
    }

    private void WorldOption(On_Utils.orig_DrawSplicedPanel orig, SpriteBatch batch, Texture2D texture,
        int x, int y, int w, int h, int left, int right, int top, int bottom, Color color)
    {
        if (Active && Main.MenuUI?.CurrentState is UIWorldCreation && w > 0 && h > 0) {
            string face = Stock(texture, ref option, "Images/UI/CharCreation/PanelGrayscale") ? "CreationOption"
                : Stock(texture, ref nameField, "Images/UI/CharCreation/CategoryPanel") ? "CreationRow" : null;
            if (face != null) {
                MobileMenuFrame.DrawTexture(batch, MobileMenuFrame.MenuTexture(face), new Rectangle(x, y, w, h), color, 1f, 8);
                return;
            }
        }
        orig(batch, texture, x, y, w, h, left, right, top, bottom, color);
    }

    private static void WorldPreview(ILContext il)
    {
        var cursor = new ILCursor(il);
        // Keep native difficulty/evil/size decisions and fit each layer to its native extent.
        while (cursor.TryGotoNext(MoveType.Before, i => i.Operand is MethodReference m &&
            m.DeclaringType?.FullName == typeof(SpriteBatch).FullName && m.Name == "Draw" && m.Parameters.Count == 3 &&
            m.Parameters[1].ParameterType?.FullName == typeof(Vector2).FullName &&
            m.Parameters[2].ParameterType?.FullName == typeof(Color).FullName)) {
            var load = cursor.Prev;
            while (load != null && load.Operand is not FieldReference { DeclaringType.Name: nameof(UIWorldCreationPreview) })
                load = load.Previous;
            string layer = (load?.Operand as FieldReference)?.Name switch {
                "_BackgroundNormalTexture" => "Sky", "_BackgroundExpertTexture" => "ExpertSky",
                "_BackgroundMasterTexture" => "MasterSky", "_SizeSmallTexture" => "Small",
                "_SizeMediumTexture" => "Medium", "_SizeLargeTexture" => "Large",
                "_EvilRandomTexture" => "EvilRandom", "_EvilCorruptionTexture" => "EvilCorruption",
                "_EvilCrimsonTexture" => "EvilCrimson", "_BunnyNormalTexture" => "ClassicBunny",
                "_BunnyExpertTexture" or "_BunnyMasterTexture" => "ExpertBunny", "_BunnyCreativeTexture" => "JourneyBunny",
                "_BorderTexture" => "Border", _ => null
            };
            if (layer == null) { cursor.Index++; continue; }
            string path = "MobileMenu/WorldPreview" + layer;
            cursor.Remove();
            cursor.EmitDelegate<Action<SpriteBatch, Texture2D, Vector2, Color>>((batch, native, position, tint) => {
                if (!Active) { batch.Draw(native, position, tint); return; }
                var pe = UiTextureAssets.Request(path).Value;
                batch.Draw(pe, position, null, tint, 0f, Vector2.Zero, native.Size() / pe.Size(), SpriteEffects.None, 0f);
            });
        }
    }
}
