using System;
using System.Collections.Generic;
using System.Text;
using System.Threading.Tasks;
using Terraria;
using Terraria.DataStructures;
using Terraria.ID;
using Terraria.Localization;
using Terraria.ModLoader;
using static MobileJoystick.PlayerPreviewStorage;

namespace MobileJoystick;

// Mod IDs and internal names survive load-order changes. Never persist a mod's numeric item ID as a key.
internal sealed class PlayerPreviewCatalog : MobileSystem
{
    private string exportedLanguage;
    private Task publication = Task.CompletedTask;

    private static string Asset(string value)
    {
        if (string.IsNullOrEmpty(value) || value.Length > 512 || value.IndexOfAny(['\r','\n','\t','\0']) >= 0) return "";
        return value.Replace('\\','/');
    }

    // Item.ToolTip is the localized text already resolved by tML, including references,
    // formatting and translation packs. Do not simulate hovering every sample or run equip hooks.
    internal static string BaseTooltip(Item item)
    {
        var tip = item.ToolTip;
        if (tip == null || tip.Lines <= 0) return "";
        if (tip.Lines == 1) return Limit(tip.GetLine(0), 4096).Trim();
        var lines = new StringBuilder();
        for (int i = 0; i < Math.Min(tip.Lines, 128) && lines.Length < 4096; i++) {
            if (i > 0) lines.Append('\n');
            lines.Append(Limit(tip.GetLine(i), 4096 - lines.Length));
        }
        return lines.ToString().Trim();
    }

    private static string Limit(string value, int count) => value == null ? "" : value.Length <= count ? value : value[..count];

    public override void PostSetupContent() => Export(true);

    public override void PostUpdateInput()
    {
        if (Main.gameMenu && Main.menuMode == 0 && publication.IsCompleted && exportedLanguage != Language.ActiveCulture.Name)
            Export(exportedLanguage == null);
    }

    private void Export(bool equipment)
    {
        if (Main.dedServ || string.IsNullOrWhiteSpace(Main.PlayerPath)) return;
        try {
            var players = Main.PlayerPath;
            var language = Language.ActiveCulture.Name;
            var rows = equipment ? new StringBuilder() : null;
            var items = new List<ItemText>();
            int budget = 8 * 1024 * 1024;
            int length = ItemLoader.ItemCount;
            for (int type = 1; type < length; type++) {
                try {
                    var mod = type < ItemID.Count ? null : ItemLoader.GetItem(type);
                    string key = type < ItemID.Count ? FormattableString.Invariant($"Terraria/{type}") : Asset(mod?.FullName);
                    if (key.Length == 0) continue;
                    ContentSamples.ItemsByType.TryGetValue(type, out var sample);
                    sample ??= mod?.Item;
                    if (sample != null && budget > 0 && items.Count < 100_000) {
                        try {
                            string name = Limit(Lang.GetItemNameValue(type), 256);
                            string tip = BaseTooltip(sample);
                            budget -= key.Length + name.Length + tip.Length + 48;
                            items.Add(new ItemText(key, sample.defense, name, tip));
                        } catch (Exception) { /* Still cache the frame even if localization failed. */ }
                    }
                    if (rows == null || rows.Length >= 3_000_000) continue;
                    var animation = type < Main.itemAnimations.Length ? Main.itemAnimations[type] : null;
                    int count = animation is DrawAnimationVertical vertical ? vertical.FrameCount : 0;
                    if (count <= 1 && type < ItemID.Sets.IsFood.Length && ItemID.Sets.IsFood[type]) count = 3;
                    if (mod == null) {
                        if (count > 1) rows.Append(FormattableString.Invariant($"{key}\t{count}\t\t\n"));
                        continue;
                    }
                    var icon = Asset(mod.Texture);
                    if (icon.StartsWith(mod.Mod.Name + "/", StringComparison.OrdinalIgnoreCase) &&
                        icon.EndsWith("/" + mod.Name, StringComparison.OrdinalIgnoreCase)) icon = "";
                    string wing = "";
                    try {
                        int slot = sample?.wingSlot ?? 0;
                        if (slot <= 0) slot = EquipLoader.GetEquipSlot(mod.Mod, mod.Name, EquipType.Wings);
                        if (slot is > 0 and <= 46) wing = "Terraria/Images/Wings_" + slot;
                        else if (slot > 0) wing = Asset(EquipLoader.GetEquipTexture(EquipType.Wings, slot)?.Texture);
                    } catch (Exception) { /* Keep the animation even if no matching wing slot exists. */ }
                    if (count > 1 || icon.Length > 0 || wing.Length > 0)
                        rows.Append(FormattableString.Invariant($"{key}\t{count}\t{icon}\t{wing}\n"));
                } catch (Exception) { /* One content provider must not invalidate other items. */ }
            }
            var data = rows?.ToString();
            exportedLanguage = language;
            publication = Task.Run(() => {
                try { PublishCatalog(players, data, language, items); }
                catch (Exception e) { MobileControlsSession.Logger.Warn("Could not cache preview equipment", e); }
            });
        } catch (Exception e) {
            exportedLanguage = Language.ActiveCulture.Name;
            MobileControlsSession.Logger.Warn("Could not collect preview equipment", e);
        }
    }
}
