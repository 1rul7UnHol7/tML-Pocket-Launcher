using System.Collections.Generic;
using System.Linq;
using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Graphics;
using Terraria;
using Terraria.GameInput;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileJoystickSystem : MobileSystem
{
	private IDisposable androidBackKeyboardHook;
	private IDisposable mouseButtonsHook;
	private IDisposable targetLockHook;

	public override void Load()
	{
		if (Main.dedServ) {
			return;
		}
		MobileTouchInput.Load();
		On_PlayerInput.SetZoom_UI += MobileUiScale.SetZoomUI;
		IL_IngameOptions.Draw += MobileUiScale.LimitNativeSlider;
		androidBackKeyboardHook = MobileKeyboardBindings.InstallBackInput();
		mouseButtonsHook = MobileMouseButtons.Install();
		targetLockHook = MobileTargetLock.Install();
		On_Main.DoUpdate_HandleInput += MobileKeyboardBindings.HandleInput;
		On_Main.DrawInterface_36_Cursor += CaptureNativeCursor;
		On_Main.DrawCursor += DrawNativeCursor;
		On_Main.DrawThickCursor += DrawNativeCursorBorder;
		On_Main.Draw += DrawTitleCursor;
		On_Main.DrawInterface += ClearSynthesizedMouseBeforeInterface;
		On_Player.QuickGrapple += MobileJoystickInput.AimNativeGrapple;
		On_Player.LookForTileInteractions += MobileWorldInteraction.LookForInteractions;
		IL_Player.ItemCheck_ManageRightClickFeatures += MobileWorldInteraction.AllowCombatAlternateUse;
		On_Player.ItemCheck += ApplyItemCheckInput;
		On_Main.DoUpdateInWorld += MobileMouseButtons.UpdateWorld;
		On_Main.HoverOverNPCs += MobileWorldInteraction.HoverOverNpcs;

	}

	public override void Unload()
	{
		MobileTouchInput.Unload();
		drawnRadials.Clear();
		expandedMenus.Clear();
		RadialMotion.Clear();
		if (!Main.dedServ) {
			On_PlayerInput.SetZoom_UI -= MobileUiScale.SetZoomUI;
			IL_IngameOptions.Draw -= MobileUiScale.LimitNativeSlider;
			MobileUiScale.Restore();
			On_Main.DoUpdate_HandleInput -= MobileKeyboardBindings.HandleInput;
			androidBackKeyboardHook?.Dispose();
			mouseButtonsHook?.Dispose();
			targetLockHook?.Dispose();
			On_Main.DrawInterface_36_Cursor -= CaptureNativeCursor;
			On_Main.DrawCursor -= DrawNativeCursor;
			On_Main.DrawThickCursor -= DrawNativeCursorBorder;
			On_Main.Draw -= DrawTitleCursor;
			On_Main.DrawInterface -= ClearSynthesizedMouseBeforeInterface;
		}
		if (!Main.dedServ) On_Player.QuickGrapple -= MobileJoystickInput.AimNativeGrapple;
		if (!Main.dedServ) On_Player.LookForTileInteractions -= MobileWorldInteraction.LookForInteractions;
		if (!Main.dedServ) IL_Player.ItemCheck_ManageRightClickFeatures -= MobileWorldInteraction.AllowCombatAlternateUse;
		if (!Main.dedServ) On_Player.ItemCheck -= ApplyItemCheckInput;
		if (!Main.dedServ) On_Main.DoUpdateInWorld -= MobileMouseButtons.UpdateWorld;
		if (!Main.dedServ) On_Main.HoverOverNPCs -= MobileWorldInteraction.HoverOverNpcs;
		MobileWorldInteraction.Reset();
		MobileJoystickInput.Reset();
		InputDeviceHud.UnloadRgb();
		MobileFlameCross.Unload();
		NativeControlTheme.Unload();
		UiTextureAssets.Unload();
		DefaultControlTextures.Unload();
		ModKeybindArtwork.Unload();
	}

	public override void PostSetupContent()
	{
		if (!Main.dedServ) DefaultControlTextures.Load();
	}

	public override void OnWorldUnload() { drawnRadials.Clear(); expandedMenus.Clear(); RadialMotion.Clear(); MobileJoystickInput.Reset(); MobileTouchInput.Reset(); MobileInteractionHighlight.Clear(); MobileControlArtwork.ClearCache(); MobileItemDrawing.ResetSpriteBatchCacheLookup(); }

	public override void PostUpdateInput()
	{
		if (!Main.hasFocus) MobileTouchInput.Reset(preserveContactIdentities: true);
		MobileJoystickInput.Update();
		bool mobileUi = MobileJoystickConfig.Instance?.EnableMobileControls == true;
		if (MobileInventorySystem.Enabled)
			MobileControlsSession.Get<MobileInventorySystem>().ReadPointer();
		if (mobileUi) {
			MobileModPopupTouch.Update();
			MobileWorldInteraction.UpdateInput();
			MobileJoystickInput.PublishWeaponPointer();
			MobileWorldInteraction.SyncDirectionalCross();
			MobileTargetLock.SampleCursor();
		}
		MobileJoystickInput.ApplyGameplayTriggers();
		// Apply the chord after ordinary right-click handling, which can suppress left-click.
		MobileMouseButtons.Apply(MobileJoystickInput.IsActionDown(MobileControlAction.MouseMiddle),
			MobileJoystickInput.IsActionDown(MobileControlAction.MouseLeftAndRight));
		if (MobileInventorySystem.Enabled) {
			MobileInventorySystem.RouteItemDetailsInput();
			MobileInventorySystem.DispatchSelectedItemRightClick();
		}
		MobileDashInput.Update();
		MobileModKeybinds.Apply();
		MobileDashInput.ApplyHorizontalTriggers();
		if (MobileJoystickInput.EnabledThisFrame) MobileMouseButtons.RememberPointer();
	}

	private static void ClearSynthesizedMouseBeforeInterface(On_Main.orig_DrawInterface orig, Main self, GameTime gameTime)
	{
		MobileJoystickInput.ClearSynthesizedWorldMouseLeft();
		orig(self, gameTime);
	}

	private static void ApplyItemCheckInput(On_Player.orig_ItemCheck orig, Player player)
	{
		if (MobileJoystickConfig.Instance?.EnableMobileControls != true) {
			orig(player);
			return;
		}
		bool npcHud = MobileJoystickInput.ShowNpcControls;
		bool npcUse = npcHud && MobileJoystickInput.ItemUseControlHeld
			&& (!MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.ControlMouseChord);
		if (player.whoAmI == Main.myPlayer && MobileJoystickInput.CanUseWorldItem
			&& (npcUse || MobileJoystickInput.SmartCursorToolUseHeld) && !MobileWorldInteraction.DirectUseHeld
			&& !MobileJoystickPlayer.CursorUseApplied && (npcHud || (Main.playerInventory ? MobileInventorySystem.Active : !MobileInventorySystem.BlocksWorldUse))) {
			// Player.Update already enforced the UI latch. ItemCheck owns reuse while held.
			if (!player.delayUseItem) player.controlUseItem = true;
			player.mouseInterface = false;
			Main.blockMouse = false;
		}
		MobileWorldInteraction.BeforeItemCheck(player);
		MobileJoystickPlayer.FaceStickAttack(player);
		orig(player);
	}

	private static bool HideNativeCursor => MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& !PlayerInput.UsingGamepad && !MobileTouchInput.UsingKeyboardMouse && !MobileTrackpad.Enabled
		&& (MobileJoystickInput.EnabledThisFrame && !Main.mapFullscreen && !Main.hideUI && !MobileMenuSystem.DrawingEditorHud
			&& (MobileJoystickInput.ShowTouchCrosshair || MobileJoystickInput.GrappleOwnsCursor || MobileJoystickInput.AimOnlyWorld || MobileJoystickInput.KeepPrecisionAim)
			|| !InputDeviceHud.MouseVisible && (MobileJoystickConfig.Instance?.ShowMouseCursor != true || MobileJoystickInput.AimOnlyWorld || MobileJoystickInput.HasButtonAimContact));
	private static bool drawTitleCursor;
	private static bool CanDrawNativeCursor => !HideNativeCursor && (!Main.gameMenu || drawTitleCursor);
	private static void CaptureNativeCursor(On_Main.orig_DrawInterface_36_Cursor orig)
	{
		if (CanDrawNativeCursor && !Main.gameMenu && MobileJoystickInput.EnabledThisFrame)
			MobileJoystickInput.DrawnCursor ??= Vector2.Transform(new Vector2(Main.mouseX, Main.mouseY), Main.UIScaleMatrix);
		orig();
	}
	private static void DrawNativeCursor(On_Main.orig_DrawCursor orig, Vector2 bonus, bool smart)
	{
		if (CanDrawNativeCursor) orig(bonus, smart);
	}
	private static Vector2 DrawNativeCursorBorder(On_Main.orig_DrawThickCursor orig, bool smart)
		=> CanDrawNativeCursor ? orig(smart) : Vector2.Zero;

	// Draw the NPC HUD in the final pass while the dialogue or shop owns touch input.
	private static bool ShowInventoryControls => MobileJoystickInput.InventoryGameplayControls || MobileJoystickInput.ShowNpcControls;

	// Later interface layers can cover a successfully drawn control layer. Use the final
	// physical-pixel pass during exploration, keeping modal and editor layers in order.
	private static bool DrawWorldControlsLast => MobileJoystickInput.EnabledThisFrame && Main.hasFocus
		&& !Main.gameMenu && !Main.hideUI && !Terraria.Graphics.Capture.CaptureManager.Instance.Active
		&& (MobileJoystickConfig.Instance?.IsRalMode == true
			|| !Main.mapFullscreen && !Main.playerInventory
			&& !Main.ingameOptionsWindow && !Main.inFancyUI && !Main.drawingPlayerChat && !MobileChatSystem.IsOpen
			&& !MobileInventorySystem.HotbarDetailsOpen && !MobileWorldInteraction.ShowMagnifier
			&& !Main.editChest && !Main.editSign && !Main.hairWindow && !Main.CreativeMenu.Enabled
			&& !Main.LocalPlayer.creativeInterface && !Main.LocalPlayer.tileEntityAnchor.InUse && Main.LocalPlayer.talkNPC < 0);

	private static void DrawTitleCursor(On_Main.orig_Draw orig, Main main, GameTime time)
	{
		ControlsDrawnInLayer = false;
		MobileJoystickInput.DrawnCursor = null;
		MobilePrecisionMagnifier.BeginCursorFrame();
		MobileHotbarDrawn = false;
		if (MobileWorldInteraction.MaskWorldClickInUi) {
			// Keep simulation input intact, but never replay a world press in the HUD.
			bool right = Main.mouseRight, release = Main.mouseRightRelease;
			try {
				Main.mouseRight = Main.mouseRightRelease = false;
				orig(main, time);
			} finally { Main.mouseRight = right; Main.mouseRightRelease = release; }
		} else orig(main, time);
		bool inventoryControls = ShowInventoryControls;
		bool drawFinalControls = !ControlsDrawnInLayer && (inventoryControls || DrawWorldControlsLast);
		var padPointer = Main.hasFocus && !Main.gameMenu && !Main.hideUI && !Main.mapFullscreen
			&& !Main.ingameOptionsWindow && !Main.inFancyUI ? MobileJoystickInput.TouchpadPointer : null;
		if (drawFinalControls || padPointer.HasValue || MobileInventorySystem.Active && !Main.hideUI && !Main.mapFullscreen) {
			MobileItemDrawing.InvalidateSpriteBatchCache();
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise);
			try {
				if (drawFinalControls)
					MobileControlsSession.Get<MobileJoystickSystem>().DrawControls(inventoryOverlay: inventoryControls, finalPass: true);
				if (MobileInventorySystem.Active)
					MobileControlsSession.Get<MobileInventorySystem>().DrawInventoryForeground();
				// The pointer may be operating a window drawn above the pad itself.
				if (padPointer is { } point) {
					MobileJoystickInput.DrawnCursor = point;
					MobilePrecisionMagnifier.DrawWorldCross(Main.spriteBatch, point, MobilePrecisionMagnifier.MarkerScale);
				}
			}
			finally { Main.spriteBatch.End(); }
		}
		MobileKeyboardButton.Draw(Main.spriteBatch);
		InputDeviceHud.Draw(Main.spriteBatch);
		if (!Main.gameMenu) return;
		bool trim = MobileJoystickConfig.Instance?.EnableMobileControls == true && UiTextureAssets.UseCalamityTextures && Main.menuMode == 0;
		bool cursorVisible = !HideNativeCursor && !PlayerInput.UsingGamepad && TextureAssets.Cursors[0]?.IsLoaded == true;
		if (!trim && !cursorVisible) return;
		Vector2 cursor = (MobileTouchInput.UsingKeyboardMouse || MobileJoystickConfig.Instance?.IsPcMode == true) && !MobileTrackpad.Enabled
			? new Vector2(Main.mouseX, Main.mouseY)
			: MobileTrackpad.ScreenPosition;
		int oldX = Main.mouseX, oldY = Main.mouseY;
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.PointClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise);
		try {
			if (trim) MobileHudArtwork.DrawTitleCorners(Main.spriteBatch, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			if (!cursorVisible) return;
			drawTitleCursor = true;
			Main.mouseX = (int)cursor.X;
			Main.mouseY = (int)cursor.Y;
			Main.DrawCursor(Main.DrawThickCursor());
		}
		finally {
			drawTitleCursor = false;
			Main.mouseX = oldX;
			Main.mouseY = oldY;
			Main.spriteBatch.End();
		}
	}

	private static readonly string[] cachedStackStrings = new string[1000];
	private static readonly Dictionary<int, string> largeStackStrings = new();
	private LegacyGameInterfaceLayer mobileHotbarLayer;
	private LegacyGameInterfaceLayer mobileControlsLayer;
	internal const string ControlsLayerName = "MobileJoystick: Mobile Touch Controls";
	internal const string HotbarLayerName = "MobileJoystick: Mobile Hotbar";
	internal static bool ControlsDrawnInLayer { get; private set; }
	private static bool drawControlsBeforePanel;
	internal static bool MobileHotbarDrawn { get; private set; }

	internal static string FormatStack(int stack)
	{
		if ((uint)stack < (uint)cachedStackStrings.Length) {
			return cachedStackStrings[stack] ??= stack.ToString();
		}
		if (!largeStackStrings.TryGetValue(stack, out string text)) {
			if (largeStackStrings.Count >= 256) largeStackStrings.Clear();
			text = stack.ToString();
			largeStackStrings[stack] = text;
		}
		return text;
	}

	public override void ModifyInterfaceLayers(List<GameInterfaceLayer> layers)
	{
		if (HideNativeCursor) foreach (var layer in layers)
			if (layer.Name == "Vanilla: Cursor") layer.Active = false;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config != null && config.EnableMobileControls && !PlayerInput.UsingGamepad && !MobileJoystickInput.AutoHiddenForKeyboardMouse && (!Main.playerInventory || MobileMenuSystem.DrawingEditorHud) && !Main.gameMenu) {
			int hotbarIndex = layers.FindIndex(layer => layer.Name.Equals("Vanilla: Hotbar"));
			if (hotbarIndex != -1 && layers[hotbarIndex].Active) {
				mobileHotbarLayer ??= new LegacyGameInterfaceLayer(
					HotbarLayerName,
					() => {
						DrawMobileHotbar();
						return true;
					},
					InterfaceScaleType.None);
				mobileHotbarLayer.Active = true;
				layers[hotbarIndex] = mobileHotbarLayer;
			}
		}

		int mouseTextIndex = layers.FindIndex(layer => layer.Name.Equals("Vanilla: Mouse Text"));
		// Some UI mods replace the vanilla tooltip layer. Keep the controls in
		// the interface list when that optional insertion point is absent.
		if (mouseTextIndex == -1) mouseTextIndex = layers.Count;

		int panelIndex = layers.FindIndex(MobileExternalUiSystem.IsOpenSilkyPanel);
		bool drawBelowPanel = panelIndex >= 0 && !Main.playerInventory && !ShowInventoryControls;
		drawControlsBeforePanel = drawBelowPanel;
		if (drawBelowPanel) mouseTextIndex = Math.Min(mouseTextIndex, panelIndex);
		mobileControlsLayer ??= new LegacyGameInterfaceLayer(
			ControlsLayerName,
			() => {
				if (!ShowInventoryControls && (drawControlsBeforePanel || !DrawWorldControlsLast) && !ControlsDrawnInLayer) {
					DrawControls();
					ControlsDrawnInLayer = true;
				}
				MobilePerformanceHud.Draw(Main.spriteBatch);
				return true;
			},
			InterfaceScaleType.None);
		mobileControlsLayer.Active = true;
		layers.Insert(mouseTextIndex, mobileControlsLayer);
	}

	private void DrawControls(bool inventoryOverlay = false, bool finalPass = false)
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		bool editingHud = MobileMenuSystem.DrawingEditorHud;
		bool telescope = !editingHud && !PlayerInput.UsingGamepad && !MobileJoystickInput.AutoHiddenForKeyboardMouse && StargazingTouch.ShowMoveSticks;
		if (config == null || !editingHud && (!config.VirtualControlsEnabled || !MobileJoystickInput.EnabledThisFrame && !inventoryOverlay && !telescope)
			|| MobileMenuSystem.UsesDirectEditorTouch && !MobileMenuSystem.EditingInterfaceLayout
			|| editingHud && (Main.LocalPlayer.dead || Main.LocalPlayer.ghost || Main.LocalPlayer.talkNPC >= 0)) {
			return;
		}

		SpriteBatch spriteBatch = Main.spriteBatch;
		if (!finalPass) BeginSmoothControls(spriteBatch);
		MobileControlLayout layout = editingHud ? MobileJoystickLayout.CreateControlsLayout(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight) : MobileJoystickInput.Layout;
		if (telescope) layout = MobileJoystickLayout.CreateControlsLayout(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		else if (inventoryOverlay && (!MobileJoystickInput.EnabledThisFrame || layout.Buttons == null))
			layout = MobileJoystickInput.CreateLayout(config);
		Color color = Color.White * config.Opacity;

        foreach (MobileControlStick stick in layout.Sticks) {
			if (stick.Role == MobileJoystickRole.Grapple) continue;
			bool moving = stick.Role == MobileJoystickRole.Move;
			if (telescope ? !moving || stick.Radius <= 0 : !MobileJoystickInput.IsStickAvailable(stick)) continue;
			bool active = telescope ? StargazingTouch.MoveStick == stick : (moving ? MobileJoystickInput.IsMoveStickActive(stick) : MobileJoystickInput.IsAimStickActive(stick));
			Vector2 offset = !active ? Vector2.Zero : telescope ? StargazingTouch.Movement : moving ? MobileJoystickInput.MoveKnobOffset : MobileJoystickInput.AttackKnobOffset;
			if (CustomControlTextures.Draw(spriteBatch, stick.CustomTexture, stick.Center + offset * stick.Radius * .46f,
				new Vector2(stick.Radius * 2), LauncherControlArtwork.TextureTint(stick.Appearance, active ? Color.White : color))) continue;
			if (stick.Appearance != null) {
				LauncherControlArtwork.DrawStyledStick(spriteBatch, stick.Appearance, stick.Center, stick.Radius, offset, color, active, stick.Role, stick.TextureName);
				continue;
			}
			NativeControlTheme.Stick(spriteBatch, stick.Role, stick.Center, stick.Radius, offset, color, active, textureName: stick.TextureName);
            if (!telescope && moving && config.JoystickUpJumps)
                NativeControlTheme.Legacy(spriteBatch, "MoveJumpHint", stick.Center - new Vector2(0, stick.Radius * .76f), 25f * layout.Scale, color);
        }

		if (telescope) return;
		expandedMenus.Clear();
		foreach (MobileControlButton layoutButton in layout.Buttons) {
			var button = layoutButton;
			if (inventoryOverlay ? !MobileJoystickInput.ShowOnInventoryOverlay(button) : !MobileJoystickInput.IsButtonAvailable(button)) continue;
			var grapple = MobileJoystickInput.ActiveGrapple;
			bool aimingHook = button.Action == MobileControlAction.Grapple && grapple.Active
				&& grapple.Button.Id == button.Id && grapple.Button.Center == button.Center;
			if (aimingHook) {
				DrawTexture(spriteBatch, "PhoneGrapplePad", button.Center, button.Radius * 2.6f,
					UiTextureAssets.UseCalamityTextures ? color * .42f : new Color(26, 40, 48) * (color.A / 255f));
				button = button with { Center = button.Center + grapple.KnobOffset * button.Radius };
			}
			// Resolve the moving knob before the launcher, texture and theme shortcuts.
			// Only the draw copy changes. The original hit area stays put.
			bool aimingInteract = MobileJoystickInput.IsInteractStick(button);
			if (aimingInteract) {
				Vector2 offset = MobileJoystickInput.InteractKnobOffset;
				var style = button.Launcher ?? button.Appearance;
				if (style == null && string.IsNullOrEmpty(button.CustomTexture) && !UiTextureAssets.UseCalamityTextures) {
					NativeControlTheme.Stick(spriteBatch, MobileJoystickRole.Aim, button.Center, button.Radius * 1.4f,
						offset, Color.White, true, itemOverride: MobileJoystickInput.GetPriorityRightClickOrHeldItem());
					continue;
				}
				if (style is { GameArtwork: false })
					LauncherControlArtwork.DrawSurface(spriteBatch, style, button.Center, button.Radius * 1.4f, color, true);
				else DrawTexture(spriteBatch, "PhoneGrapplePad", button.Center, button.Radius * 2.8f, color * .42f);
				button = button with {
					Center = button.Center + offset * button.Radius * .64f,
					Radius = button.Radius * .7f, Dimensions = button.Dimensions * .7f
				};
			}
			if (LauncherControlArtwork.DrawModButton(spriteBatch, button, color, MobileModKeybinds.IsHeld(button.ModKeybind))) continue;
			if (button.Launcher != null) {
				LauncherControlArtwork.Draw(spriteBatch, button, color, selected: aimingInteract);
				if (button.Launcher.Type == "radialmenu") {
					var gesture = MobileJoystickInput.LauncherState(button.Id);
					var pose = RadialMotion.Sample(button, gesture != null, gesture?.Sector ?? -1,
						button.Launcher.Number("expandDuration", 150), gesture?.Started);
					if (pose.Phase > 0) expandedMenus.Add((button, pose));
				}
				continue;
			}
			if (!inventoryOverlay && button.Id == null && button.Action is MobileControlAction.Inventory or MobileControlAction.Settings) {
				bool pressed = MobileJoystickInput.IsActionDown(button.Action);
				DrawTexture(spriteBatch, button.TextureName, button.Center, button.Radius * 2f * (pressed ? .88f : .8f), pressed ? Color.White : color);
				continue;
			}

			bool active = button.Action switch {
				MobileControlAction.ModKeybind => MobileModKeybinds.IsHeld(button.ModKeybind),
				MobileControlAction.KeyboardKey => MobileKeyboardBindings.IsHeld(button.KeyboardKey),
				MobileControlAction.Grapple => aimingHook,
				MobileControlAction.Interact => aimingInteract || MobileJoystickInput.IsActionDown(button.Action),
				MobileControlAction.PerformanceDisplay => MobilePerformanceHud.Visible,
				MobileControlAction.SwapUseInteract => MobileJoystickInput.UseInteractSwapped,
				_ => MobileJoystickInput.IsActionDown(button.Action)
			};
			if (LauncherControlArtwork.DrawGameButton(spriteBatch, button, color, active)) continue;
			if (!MobileControlArtwork.ShowLockedTarget(button.Action) && CustomControlTextures.Draw(spriteBatch,
				button.CustomTexture, button.Center, new Vector2(button.Radius * 2), LauncherControlArtwork.TextureTint(button.Appearance, active ? Color.White : color))) continue;
			if (button.Appearance != null) {
				LauncherControlArtwork.DrawStyledButton(spriteBatch, button, color, active);
				continue;
			}
			if (MobileHudArtwork.DrawToolbar(button, MobileJoystickInput.IsActionDown(button.Action))) continue;
			if (button.Action == MobileControlAction.KeyboardKey) {
				DrawTexture(spriteBatch, button.TextureName, button.Center, button.Radius * 2f, active ? Color.White : color);
				LauncherControlArtwork.DrawFittedButtonLabel(spriteBatch, MobileKeyboardBindings.Label(button.KeyboardKey), button.Center,
					new Vector2(button.Radius * 2), active ? Color.White : color);
				continue;
			}
			if (button.Action != MobileControlAction.Heal && MobileControlArtwork.DrawButton(spriteBatch, button.Action, button.Center, button.Radius, color,
				active, textureName: GetButtonTexture(button))) continue;
			if (button.Action == MobileControlAction.Interact) {
				DrawItemButton(spriteBatch, button.Center, button.Radius, MobileJoystickInput.GetPriorityRightClickOrHeldItem(), active ? Color.White : color);
				continue;
			}

			if (button.Action == MobileControlAction.UseItem) {
				DrawItemButton(spriteBatch, button.Center, button.Radius, MobileJoystickInput.GetHeldItem(), active ? Color.White : color);
				continue;
			}

			if (button.Action == MobileControlAction.Heal) {
				Item heal = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
				if (heal != null) {
					MobileControlArtwork.DrawButton(spriteBatch, button.Action, button.Center, button.Radius, color, active, heal, GetButtonTexture(button));
				}
				else {
					MobileControlArtwork.DrawButton(spriteBatch, button.Action, button.Center, button.Radius, color * .45f, resolveItem: false);
				}
				continue;
			}

			DrawTexture(spriteBatch, GetButtonTexture(button), button.Center, button.Radius * 2f, active ? Color.White : color);
		}

		// One world marker per frame. Small direction previews cannot draw the
		// building grid, acquire a target, or replace the resting stick position.
		if (!editingHud && !Main.mapFullscreen && !MobileWorldInteraction.ShowMagnifier && !MobileJoystickInput.TouchpadPointer.HasValue
			&& (!inventoryOverlay || MobileJoystickInput.ShowTouchCrosshair)
			&& MobileJoystickInput.WorldMarker is { } cursor) {
			MobileJoystickInput.DrawnCursor = cursor;
			float scale = MobilePrecisionMagnifier.MarkerScale;
			if (!MobileJoystickInput.DirectionalCursor) MobilePrecisionMagnifier.DrawAimMarker(spriteBatch, cursor, scale);
			else if (MobileJoystickInput.DirectionUsesRing) MobilePrecisionMagnifier.DrawRing(spriteBatch, cursor, scale);
			else MobilePrecisionMagnifier.DrawWorldCross(spriteBatch, cursor, scale);
		}

		foreach (var (menu, pose) in expandedMenus)
			LauncherControlArtwork.DrawExpandedMenu(spriteBatch, menu, color, pose);
		foreach (var radial in MobileJoystickInput.ActiveRadials) {
			if (inventoryOverlay && !MobileJoystickInput.ShowOnInventoryOverlay(radial.Button)) continue;
			drawnRadials[RadialMotion.Identity(radial.Button)] = radial;
		}
		foreach (var (key, wheel) in drawnRadials) {
			bool held = MobileJoystickInput.ActiveRadials.Contains(wheel);
			int slot = wheel.Selection switch {
				MobileControlAction.ZoomIn when wheel.Button.Action == MobileControlAction.Zoom => 1,
				MobileControlAction.ZoomOut when wheel.Button.Action == MobileControlAction.Zoom => 3,
				null => -1,
				_ => wheel.SelectedSlot
			};
			var pose = RadialMotion.Sample(wheel.Button, held, slot, wheel.Button.Appearance?.Number("expandDuration", 160) ?? 160);
			if (!held && pose.Phase <= 0) drawnRadials.Remove(key);
			if (pose.Phase > 0 && (!inventoryOverlay || MobileJoystickInput.ShowOnInventoryOverlay(wheel.Button)))
				DrawRadialControl(spriteBatch, color, wheel, pose);
		}
		DrawStatusText(spriteBatch, layout);
	}

	private void DrawMobileHotbar()
	{
		if (Main.mapFullscreen) return;
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return;
		}

		Player player = Main.LocalPlayer;
		if (!player.active || player.dead || player.ghost) {
			return;
		}

		SpriteBatch spriteBatch = Main.spriteBatch;
		BeginSmoothControls(spriteBatch);
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		MobileHotbarLayout layout = MobileJoystickLayout.CreateHotbarLayout(config);
		float scale = layout.EffectiveScale;

		var pointer = new Point(Main.mouseX, Main.mouseY);
		for (int i = 0; i < MobileHotbarLayout.SlotCount; i++) {
			Rectangle slot = layout.GetSlot(i);
			bool selected = player.selectedItem == i;
			Item item = player.inventory[i];
			MobileInventorySystem.DrawMobileHotbarBackground(spriteBatch, slot, selected, item);
			if (!item.IsAir) {
				DrawItemInSlot(spriteBatch, item, slot, scale);
			}

			if (slot.Contains(pointer) && !MobileNpcDialogSystem.ContainsPoint(pointer.ToVector2())
				&& !MobileJoystickInput.NpcHudCovers(pointer.ToVector2()) && !MobileExternalUiSystem.BlocksInventory(pointer.ToVector2())) {
				if (!MobileTouchInput.UsingTouch && !MobileMenuSystem.DrawingEditorHud) {
					player.mouseInterface = true;
					if (!item.IsAir) {
						Main.HoverItem = item.Clone();
						Main.hoverItemName = item.Name;
						if (Main.mouseRight && Main.mouseRightRelease) {
							ItemSlot.RightClick(player.inventory, ItemSlot.Context.InventoryItem, i);
							Recipe.FindRecipes();
							Main.mouseRightRelease = false;
						}
					}
					if (Main.mouseLeft && Main.mouseLeftRelease) {
						if (Main.mouseItem.IsAir) player.selectedItem = i;
						else {
							ItemSlot.LeftClick(player.inventory, ItemSlot.Context.InventoryItem, i);
							Recipe.FindRecipes();
						}
						Main.mouseLeftRelease = false;
					}
				}
			}
		}
		MobileHotbarDrawn = true;
		MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.Hotbar, layout.Bounds);
	}

	private static void BeginSmoothControls(SpriteBatch spriteBatch)
	{
		// These layers use physical screen coordinates. Linear sampling hides the
		// uneven stair steps that fractional scaling would create with point sampling.
		spriteBatch.End();
		spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise);
	}

	private void DrawItemButton(SpriteBatch spriteBatch, Vector2 center, float radius, Item item, Color color)
	{
		DrawTexture(spriteBatch, "ItemButtonFrame", center, radius * 2.12f, color);
		DrawButtonItemIcon(spriteBatch, item, center, radius * 1.35f, color);
	}

	private bool DrawTexture(SpriteBatch spriteBatch, string name, Vector2 center, float maxSize, Color color)
        => NativeControlTheme.Legacy(spriteBatch, name, center, maxSize, color);

	private static string GetButtonTexture(MobileControlButton button) => button.TextureName;

	private static void DrawStatusText(SpriteBatch spriteBatch, MobileControlLayout layout)
	{
		string text = MobileJoystickInput.StatusText;
		if (string.IsNullOrWhiteSpace(text) || MobileJoystickInput.StatusTextOpacity <= 0f) {
			return;
		}

		float textScale = (text == MobileJoystickInput.AimModeLabel ? 3f : 1.5f) * MathHelper.Clamp(layout.Scale * 0.5f, .78f, 1.02f) * MobileUiMetrics.FontScale;
		var config = MobileJoystickConfig.Instance;
		Vector2 screen = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		Vector2 size = FontAssets.MouseText.Value.MeasureString(text);
		if (screen.X <= 0 || screen.Y <= 0 || size.X <= 0 || size.Y <= 0) return;
		textScale = Math.Min(textScale * config.StatusTextScale, Math.Min(screen.X * .92f / size.X, screen.Y * .92f / size.Y));
		Vector2 halfSize = size * (textScale * .5f);
		Vector2 anchor = new(.5f + config.StatusTextOffsetX, .705f + config.StatusTextOffsetY);
		Vector2 position = Vector2.Clamp(screen * anchor, halfSize, screen - halfSize);
		Utils.DrawBorderString(spriteBatch, text, position, Color.White * MobileJoystickInput.StatusTextOpacity, textScale, 0.5f, 0.5f);
	}

	private static void DrawSelectedItem(SpriteBatch spriteBatch, Vector2 center, float maxSize, Color color)
	{
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return;
		}

		DrawButtonItemIcon(spriteBatch, Main.LocalPlayer.HeldItem, center, maxSize, color);
	}

	internal static void DrawItemIcon(SpriteBatch spriteBatch, Item item, Vector2 center, float maxSize, Color color)
	{
		if (item is { IsAir: false })
			MobileItemDrawing.DrawIcon(item, ItemSlot.Context.InventoryItem, spriteBatch, center, 1f, maxSize, color);
	}

	internal static void DrawButtonItemIcon(SpriteBatch spriteBatch, Item item, Vector2 center, float maxSize, Color color)
	{
		if (item is { IsAir: false } && maxSize > 0f) {
			// A procedural ModItem (e.g. CWR's rune or pilot chart) may use a 1px
			// placeholder but draw a full 32px icon in PreDrawInInventory. Give those
			// hooks a slot scale, never a pixel count. Keep vanilla glyphs fitted.
			float units = item.ModItem?.Texture is "InnoVault/Assets/placeholder2" or "InnoVault/Assets/placeholder" ? 32f : 1f;
			MobileItemDrawing.DrawIcon(item, ItemSlot.Context.InventoryItem, spriteBatch, center, maxSize / units, units, color);
		}
	}

	private static void DrawItemInSlot(SpriteBatch spriteBatch, Item item, Rectangle slot, float scale)
	{
		Vector2 center = slot.Center.ToVector2();
		MobileItemDrawing.DrawIcon(item, ItemSlot.Context.InventoryItem, spriteBatch, center, slot.Width / 52f * .9f, 32f, Color.White);

		if (item.stack > 1) {
			var font = FontAssets.ItemStack.Value;
			string stackText = FormatStack(item.stack);
			Vector2 pos = new(slot.X + 3f * scale, slot.Bottom - 15f * scale);
			Vector2 textScale = new(.72f * scale);
			Color shadow = Color.Black;
			Vector2[] dirs = Terraria.UI.Chat.ChatManager.ShadowDirections;
			for (int i = 0; i < dirs.Length; i++)
				spriteBatch.DrawString(font, stackText, pos + dirs[i] * 2f, shadow, 0f, Vector2.Zero, textScale, SpriteEffects.None, 0f);
			spriteBatch.DrawString(font, stackText, pos, Color.White, 0f, Vector2.Zero, textScale, SpriteEffects.None, 0f);
		}
	}

}
