using System;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Mono.Cecil;
using Mono.Cecil.Cil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using ReLogic.Content;
using Terraria;
using Terraria.GameInput;
using Terraria.ModLoader;

namespace MobileJoystick;

internal sealed class MobileOverhaulIconLayout : MobileSystem
{
	private const string Owner = "CalamityOverhaul";
	private const BindingFlags Flags = BindingFlags.Instance | BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public;
	private static readonly string[] Ids = { Owner + ".BrutalTab", Owner + ".AsuraTab", Owner + ".GodSmithTab", Owner + ".QuestBook" };
	private readonly List<ILHook> hooks = new();
	private static bool bound;
	private float bookScale = 1f;

	internal static bool Handles(string fullName) => bound
		&& fullName is Owner + ".Content.GameModes.UI.GameModeTabUI" or Owner + ".Content.QuestLogs.QuestLog";

	public override void PostAddRecipes()
	{
		if (!ModLoader.TryGetMod(Owner, out var mod)) return;
		try {
			var code = mod.Code;
			const string modes = Owner + ".Content.GameModes.UI.";
			var theme = code.GetType(modes + "GameModeTheme", true);
			var tabs = code.GetType(modes + "GameModeTabUI", true);
			var renderer = code.GetType(modes + "GameModeRenderer", true);
			var book = code.GetType(Owner + ".Content.QuestLogs.QuestLog", true);
			var launcher = code.GetType(Owner + ".Content.QuestLogs.QuestLogLauncher", true);
			var drawTab = renderer.GetMethod("DrawTabFallback", Flags);
			var faces = drawTab.GetParameters()[2].ParameterType;
			var brutal = theme.GetProperty("BrutalTab", Flags).GetGetMethod(true).CreateDelegate<Func<Rectangle>>();
			var asura = theme.GetMethod("AsuraTab", Flags).CreateDelegate<Func<float, Rectangle>>();
			var smith = theme.GetMethod("GodSmithTab", Flags).CreateDelegate<Func<float, Rectangle>>();
			var bookInstance = book.GetProperty("Instance", Flags).GetGetMethod(true).CreateDelegate<Func<object>>();
			var position = book.GetField("LauncherPosition", Flags) ?? throw new MissingFieldException("LauncherPosition");
			var art = book.GetField("QuestLogStart", Flags) ?? throw new MissingFieldException("QuestLogStart");

			// The same three rectangles drive flag animation, hover text and clicking.
			hooks.Add(new ILHook(tabs.GetMethod("ComputeRects", Flags), il => {
				var cursor = new ILCursor(il);
				foreach (var (method, index) in new[] { ("get_BrutalTab", 0), ("AsuraTab", 1), ("GodSmithTab", 2) }) {
					cursor.GotoNext(MoveType.After, i => i.Operand is MethodReference m && m.DeclaringType.FullName == theme.FullName && m.Name == method);
					cursor.EmitDelegate<Func<Rectangle, Rectangle>>(r => Place(index, r));
				}
			}));
			hooks.Add(new ILHook(launcher.GetMethod("Update", Flags), il => {
				var cursor = new ILCursor(il);
				cursor.GotoNext(i => i.OpCode == OpCodes.Stfld && i.Operand is FieldReference f && f.Name == "IconRect");
				cursor.EmitDelegate<Func<Rectangle, Rectangle>>(r => {
					var placed = Place(3, r);
					bookScale = placed.Width / (float)r.Width;
					return placed;
				});
			}));
			// The shadow already uses IconRect. The cover and glow share a separate scale.
			hooks.Add(new ILHook(launcher.GetMethod("Draw", Flags), il => {
				var cursor = new ILCursor(il);
				cursor.GotoNext(MoveType.After, i => i.Operand is MethodReference m && m.Name == "Draw" && m.DeclaringType.FullName == typeof(SpriteBatch).FullName,
					i => i.MatchLdcR4(1f));
				cursor.EmitDelegate<Func<float, float>>(s => s * bookScale);
			}));
			foreach (var method in new[] { tabs.GetMethod("UpdateInteraction", Flags), book.GetMethod("UpdateLauncher", Flags) }) {
				hooks.Add(new ILHook(method, il => {
					var cursor = new ILCursor(il);
					var start = cursor.DefineLabel();
					cursor.EmitDelegate<Func<bool>>(() => MobileMenuSystem.DrawingEditorScene);
					cursor.Emit(OpCodes.Brfalse, start);
					cursor.Emit(OpCodes.Ret);
					cursor.MarkLabel(start);
				}));
			}
			Action<SpriteBatch, Rectangle> Tab(string name) {
				var face = Enum.Parse(faces, name);
				return (batch, bounds) => drawTab.Invoke(null, new object[] { batch, bounds, face, 1f, 1f });
			}
			Register(0, "OverhaulBrutal", brutal, Tab("Brutal"));
			Register(1, "OverhaulAsura", () => asura(1f), Tab("Asura"));
			Register(2, "OverhaulGodSmith", () => smith(1f), Tab("GodSmith"));
			Register(3, "OverhaulQuestBook", () => {
				var origin = bookInstance() is { } log ? (Vector2)position.GetValue(log) : new Vector2(572, 108);
				return new Rectangle((int)origin.X, (int)origin.Y, 48, 48);
			}, (batch, bounds) => {
				if (art.GetValue(null) is Asset<Texture2D> asset) {
					var texture = asset.Value;
					batch.Draw(texture, bounds, new Rectangle(0, 0, texture.Width, texture.Height / 3), Color.White);
				}
			});
			bound = true;
		} catch (Exception error) {
			Unload();
			MobileControlsSession.Logger.Warn("Could not bind Calamity Overhaul inventory icons", error);
		}
	}

	private static Rectangle Place(int index, Rectangle native)
	{
		if (MobileJoystickConfig.Instance?.EnableMobileControls != true || MobileJoystickInput.UseNativeInterface
			|| ExternalUiLayoutRegistry.Layout(Ids[index]) is not { } entry) return native;
		float pixels = MobileUiScale.CurrentScale;
		if (!(pixels > 0) || PlayerInput.RealScreenWidth <= 0 || PlayerInput.RealScreenHeight <= 0) return native;
		return MobileCalamityLayout.PanelBounds(native, Math.Max(1, (int)(PlayerInput.RealScreenWidth / pixels)),
			Math.Max(1, (int)(PlayerInput.RealScreenHeight / pixels)), entry);
	}

	private static void Register(int index, string label, Func<Rectangle> nativeBounds, Action<SpriteBatch, Rectangle> draw)
	{
		Rectangle Bounds() {
			if (Main.gameMenu || Main.instance == null || PlayerInput.RealScreenWidth <= 0) return Rectangle.Empty;
			var r = Place(index, nativeBounds());
			float pixels = MobileUiScale.CurrentScale;
			int left = (int)MathF.Round(r.Left * pixels), top = (int)MathF.Round(r.Top * pixels);
			return new Rectangle(left, top, (int)MathF.Round(r.Right * pixels) - left, (int)MathF.Round(r.Bottom * pixels) - top);
		}
		if (ExternalUiLayoutRegistry.RegisterProfile(Ids[index], label, () => MobileMenuSystem.EditingMod(Owner), Bounds, () => { }, true))
			ExternalUiLayoutRegistry.Find(Ids[index]).DrawPreview = draw;
	}

	public override void Unload()
	{
		bound = false;
		foreach (var id in Ids) ExternalUiLayoutRegistry.Remove(id);
		for (int i = hooks.Count - 1; i >= 0; i--) hooks[i].Dispose();
		hooks.Clear();
	}
}
