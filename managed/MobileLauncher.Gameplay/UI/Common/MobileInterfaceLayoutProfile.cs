using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;

namespace MobileJoystick;

public enum MobileInterfaceRegion
{
	Hotbar,
	InventoryItems,
	CoinAmmo,
	InventoryActions,
	Equipment,
	Crafting,
	CalamityDifficulty,
	Housing, Pvp, Container, Shop, Reforge, StackSplit,
	Life, Mana, Buffs, Chat, Emotes, Minimap, InfoDisplays, BossBar,
	TitleSinglePlayer, TitleMultiplayer, TitleAchievements, TitleWorkshop, TitleSettings, TitleCredits, TitleExit,
	CharacterSelect, WorldSelect, MultiplayerBrowser, CharacterCreate, WorldCreate, PauseMenu, SettingsMenu, NpcDialog, PerformanceHud,
	InventoryLeftPanel, InventoryRightPanel,
	// Alternative positions for the same HUD group, kept separate from the pack's Hotbar.
	HotbarVertical, HotbarHorizontal
}

public sealed class MobileInterfaceRegionLayout
{
	public float CenterX { get; set; } = float.NaN;
	public float CenterY { get; set; } = float.NaN;
	public float Scale { get; set; } = 1f;

	public MobileInterfaceRegionLayout Clone() => new() { CenterX = CenterX, CenterY = CenterY, Scale = Scale };
}

public sealed class MobileInterfaceLayoutProfile
{
	public const int CurrentFormatVersion = 1;
	private const float MinimumScale = .5f;
	private const float MaximumScale = 2f;
	public int FormatVersion { get; set; } = CurrentFormatVersion;
	public string Style { get; set; }
	public Dictionary<string, string> InventoryTextures { get; set; }
	public Dictionary<string, MobileInterfaceRegionLayout> InventoryElements { get; set; }
	public Dictionary<string, string> InventoryElementTextures { get; set; }
	public Dictionary<string, MobileInterfaceRegionLayout> ExternalElements { get; set; }
	public Dictionary<string, JToken> Regions { get; set; } = new(StringComparer.OrdinalIgnoreCase);

	// Per-frame lookups would otherwise run Enum.ToString + JToken.ToObject on every call.
	private static readonly string[] RegionNames = Enum.GetNames<MobileInterfaceRegion>();
	private static readonly MobileInterfaceRegionLayout EmptyLayout = new();
	private Dictionary<string, JToken> cachedRegionsRef;
	private int cachedRegionsCount = -1;
	private MobileInterfaceRegionLayout[] cachedNormalized;
	private byte[] cachedState;

	[JsonIgnore]
	internal int Version { get { EnsureCache(); return version; } }
	private int version;

	private static string RegionName(MobileInterfaceRegion region)
		=> (uint)region < (uint)RegionNames.Length ? RegionNames[(int)region] : region.ToString();

	private void InvalidateCache()
	{
		cachedRegionsRef = null;
		cachedRegionsCount = -1;
		version++;
	}

	// Detects a swapped or resized Regions dictionary and drops stale normalized entries.
	private void EnsureCache()
	{
		var regions = Regions;
		if (ReferenceEquals(cachedRegionsRef, regions) && (regions?.Count ?? -1) == cachedRegionsCount && cachedState != null) return;
		if (cachedState == null) {
			cachedState = new byte[RegionNames.Length];
			cachedNormalized = new MobileInterfaceRegionLayout[RegionNames.Length];
		}
		else {
			Array.Clear(cachedState, 0, cachedState.Length);
			Array.Clear(cachedNormalized, 0, cachedNormalized.Length);
		}
		cachedRegionsRef = regions;
		cachedRegionsCount = regions?.Count ?? -1;
		version++;
	}

	private bool TryGetCached(MobileInterfaceRegion region, out MobileInterfaceRegionLayout normalized)
	{
		EnsureCache();
		var regions = Regions;

		if ((uint)region >= (uint)RegionNames.Length) {
			if (TryRead(region, out MobileInterfaceRegionLayout other) && IsFinite(other.CenterX) && IsFinite(other.CenterY) && IsFinite(other.Scale)) {
				normalized = Normalize(other);
				return true;
			}
			normalized = null;
			return false;
		}

		int idx = (int)region;
		switch (cachedState[idx]) {
			case 2:
				normalized = cachedNormalized[idx];
				return true;
			case 1:
				normalized = null;
				return false;
		}

		if (regions != null && regions.TryGetValue(RegionNames[idx], out JToken token) && TryReadToken(token, out MobileInterfaceRegionLayout raw)
			&& IsFinite(raw.CenterX) && IsFinite(raw.CenterY) && IsFinite(raw.Scale)) {
			cachedNormalized[idx] = Normalize(raw);
			cachedState[idx] = 2;
			normalized = cachedNormalized[idx];
			return true;
		}

		cachedState[idx] = 1;
		normalized = null;
		return false;
	}

	public MobileInterfaceRegionLayout Get(MobileInterfaceRegion region)
		=> TryGetCached(region, out MobileInterfaceRegionLayout layout) ? layout : EmptyLayout;

	public void Set(MobileInterfaceRegion region, MobileInterfaceRegionLayout layout)
	{
		Regions ??= new Dictionary<string, JToken>(StringComparer.OrdinalIgnoreCase);
		Regions[RegionName(region)] = JObject.FromObject(Normalize(layout ?? new MobileInterfaceRegionLayout()));
		FormatVersion = CurrentFormatVersion;
		InvalidateCache();
	}

	public bool Has(MobileInterfaceRegion region) => TryGetCached(region, out _);

	public MobileInterfaceLayoutProfile Clone()
	{
		var clone = new MobileInterfaceLayoutProfile { FormatVersion = CurrentFormatVersion, Style = Style };
		clone.ExternalElements = CopyExternalElements();
		if (InventoryTextures != null) clone.InventoryTextures = new(InventoryTextures, StringComparer.Ordinal);
		if (InventoryElementTextures != null) clone.InventoryElementTextures = new(InventoryElementTextures, StringComparer.Ordinal);
		if (InventoryElements != null) {
			clone.InventoryElements = new(StringComparer.Ordinal);
			foreach (var pair in InventoryElements) {
				if (pair.Value != null && IsFinite(pair.Value.CenterX) && IsFinite(pair.Value.CenterY) && IsFinite(pair.Value.Scale))
					clone.InventoryElements.Add(pair.Key, Normalize(pair.Value));
			}
		}
		if (Regions != null)
			foreach (var pair in Regions)
				if (Enum.TryParse(pair.Key, true, out MobileInterfaceRegion region) && Enum.IsDefined(typeof(MobileInterfaceRegion), region)
					&& TryRead(region, out MobileInterfaceRegionLayout entry) && IsFinite(entry.CenterX) && IsFinite(entry.CenterY) && IsFinite(entry.Scale))
					clone.Set(region, entry);
		return clone;
	}

	private Dictionary<string, MobileInterfaceRegionLayout> CopyExternalElements()
	{
		if (ExternalElements == null) return null;
		var copy = new Dictionary<string, MobileInterfaceRegionLayout>(StringComparer.Ordinal);
		foreach (var (id, entry) in ExternalElements) {
			if (id.Length > 0 && entry != null && IsFinite(entry.CenterX) && IsFinite(entry.CenterY) && IsFinite(entry.Scale))
				copy[id] = Normalize(entry);
		}
		return copy;
	}

	public void Validate()
	{
		ExternalElements = CopyExternalElements();
		if (Style is not ("calamity" or "player" or "svg")) Style = null;
		InvalidateCache();
		if ((FormatVersion != 0 && FormatVersion != CurrentFormatVersion) || Regions == null) {
			FormatVersion = CurrentFormatVersion;
			Regions = new Dictionary<string, JToken>(StringComparer.OrdinalIgnoreCase);
			return;
		}
		FormatVersion = CurrentFormatVersion;

		var valid = new Dictionary<string, JToken>(StringComparer.OrdinalIgnoreCase);
		foreach (var pair in Regions) {
			if (!Enum.TryParse(pair.Key, true, out MobileInterfaceRegion region) || !Enum.IsDefined(typeof(MobileInterfaceRegion), region)
				|| !TryReadToken(pair.Value, out MobileInterfaceRegionLayout layout)
				|| !IsFinite(layout.CenterX) || !IsFinite(layout.CenterY) || !IsFinite(layout.Scale)) continue;
			valid[RegionName(region)] = JObject.FromObject(Normalize(layout));
		}
		Regions = valid;
		InvalidateCache();
	}

	public void Reset(MobileInterfaceRegion region)
	{
		Regions?.Remove(RegionName(region));
		InvalidateCache();
	}

	public static Rectangle Transform(MobileInterfaceRegionLayout entry, Rectangle rectangle, Rectangle defaultGroupBounds, Rectangle viewport)
		=> Transform(entry, rectangle, defaultGroupBounds, viewport, viewport);

	public static Rectangle Transform(MobileInterfaceRegionLayout entry, Rectangle rectangle, Rectangle defaultGroupBounds, Rectangle viewport, Rectangle usableBounds, bool fitHeight = true)
	{
		if (entry == null || !IsFinite(entry.CenterX) || !IsFinite(entry.CenterY) || !IsFinite(entry.Scale)) return rectangle;
		var (center, scale) = Placement(entry, defaultGroupBounds, viewport, usableBounds, fitHeight);
		float x = center.X + (rectangle.X - defaultGroupBounds.Center.X) * scale;
		float y = center.Y + (rectangle.Y - defaultGroupBounds.Center.Y) * scale;
		int width = Math.Max(1, (int)MathF.Round(rectangle.Width * scale));
		int height = Math.Max(1, (int)MathF.Round(rectangle.Height * scale));
		return new Rectangle((int)MathF.Round(x), (int)MathF.Round(y), width, height);
	}

	internal static (Vector2 Center, float Scale) Placement(MobileInterfaceRegionLayout entry, Rectangle group, Rectangle viewport, Rectangle safe, bool fitHeight = true)
	{
		float scale = Math.Clamp(entry.Scale, MinimumScale, MaximumScaleFor(group, safe, fitHeight));
		float halfWidth = Math.Min(group.Width * scale * .5f, safe.Width * .5f);
		float halfHeight = Math.Min(group.Height * scale * .5f, safe.Height * .5f);
		float x = Math.Clamp(entry.CenterX, 0f, 1f) * viewport.Width + viewport.X;
		float y = Math.Clamp(entry.CenterY, 0f, 1f) * viewport.Height + viewport.Y;
		return (new Vector2(Math.Clamp(x, safe.Left + halfWidth, safe.Right - halfWidth),
			Math.Clamp(y, safe.Top + halfHeight, safe.Bottom - halfHeight)), scale);
	}

	public static float MaximumScaleFor(Rectangle groupBounds, Rectangle usableBounds, bool fitHeight = true)
	{
		if (groupBounds.Width <= 0 || groupBounds.Height <= 0) return MaximumScale;
		float fitWidth = usableBounds.Width / (float)groupBounds.Width;
		float fit = fitHeight ? Math.Min(fitWidth, usableBounds.Height / (float)groupBounds.Height) : fitWidth;
		return Math.Clamp(fit, MinimumScale, MaximumScale);
	}

	public static MobileInterfaceRegionLayout Normalize(MobileInterfaceRegionLayout layout)
	{
		if (layout == null || !IsFinite(layout.CenterX) || !IsFinite(layout.CenterY) || !IsFinite(layout.Scale))
			return new MobileInterfaceRegionLayout();
		return new MobileInterfaceRegionLayout {
			CenterX = Math.Clamp(layout.CenterX, 0f, 1f),
			CenterY = Math.Clamp(layout.CenterY, 0f, 1f),
			Scale = Math.Clamp(layout.Scale, MinimumScale, MaximumScale)
		};
	}

	private bool TryRead(MobileInterfaceRegion region, out MobileInterfaceRegionLayout layout)
	{
		layout = null;
		return Regions != null && Regions.TryGetValue(RegionName(region), out JToken token) && TryReadToken(token, out layout);
	}

	private static bool TryReadToken(JToken token, out MobileInterfaceRegionLayout layout)
	{
		layout = null;
		try {
			layout = token?.ToObject<MobileInterfaceRegionLayout>();
			return layout != null;
		}
		catch (JsonException) {
			return false;
		}
		catch (ArgumentException) {
			return false;
		}
	}

	private static bool IsFinite(float value) => !float.IsNaN(value) && !float.IsInfinity(value);
}
