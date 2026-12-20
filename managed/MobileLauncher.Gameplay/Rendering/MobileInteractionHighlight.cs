using System;
using System.Collections.Generic;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ModLoader;

namespace MobileJoystick;

// Reuse the current NPC frame and profile so movement and animation keep their outline.
public sealed class MobileInteractionHighlight
{
	private const int MaxCachedSilhouettes = 32;
	private const int MaxCachedPixels = 4_000_000; // 16 MB of RGBA8 masks across the fallback cache.
	private static int cachedPixels;
	private static Effect shaderSource, outlineEffect;

	private sealed class CachedSilhouette
	{
		internal Texture2D Texture;
		internal long LastUsed;
	}
	private static readonly Dictionary<Texture2D, CachedSilhouette> silhouettes = new();
	private static long silhouetteUseCounter;
	private static Color[] pixelScratch;
	internal static bool IsTarget(NPC npc) => MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& !Main.gameMenu && !Main.playerInventory && !Main.mapFullscreen
		&& (MobileInteractionTarget.HasAim || MobileNpcDialogSystem.IsTalking)
		&& ReferenceEquals(MobileInteractionArtwork.TargetNpc(), npc);

	public static bool PreDraw(NPC npc, SpriteBatch spriteBatch, Vector2 screenPos, Color drawColor)
	{
		if (IsTarget(npc)) DrawOutline(spriteBatch, npc, screenPos);
		return true;
	}

	internal static void DrawOutline(SpriteBatch batch, NPC npc, Vector2 screenPos)
	{
		Texture2D source = TextureAssets.Npc[npc.type].Value;
		Rectangle frame = npc.frame;
		if (source == null || source.IsDisposed || frame.Width <= 0 || frame.Height <= 0 || !source.Bounds.Contains(frame)
			|| (long)source.Width * source.Height > MaxCachedPixels) return;
		Effect effect = MobileItemDrawing.Sort(batch) == SpriteSortMode.Deferred && MobileItemDrawing.BatchEffect(batch) == null
			? PrepareEffect() : null;
		if (effect == null || effect.GraphicsDevice != batch.GraphicsDevice) {
			// Keep the caller's sorting and shader intact for nonstandard batches.
			DrawRim(batch, FallbackMask(source), npc, frame, screenPos);
			return;
		}

		var blend = MobileItemDrawing.Blend(batch);
		var sampler = MobileItemDrawing.Sampler(batch);
		var depth = MobileItemDrawing.Depth(batch);
		var rasterizer = MobileItemDrawing.Rasterizer(batch);
		var transform = MobileItemDrawing.Transform(batch);
		batch.End();
		try {
			batch.Begin(SpriteSortMode.Deferred, blend, sampler, depth, rasterizer, effect, transform);
			try { DrawRim(batch, source, npc, frame, screenPos); }
			finally { batch.End(); }
		}
		finally {
			batch.Begin(SpriteSortMode.Deferred, blend, sampler, depth, rasterizer, null, transform);
		}
	}

	// SpriteBatch applies every pass in a technique. Restrict only our private clone to
	// ColorOnly, which multiplies the vertex tint by the sampled alpha in one batch.
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "elements")]
	private static extern ref List<EffectPass> PassList(EffectPassCollection passes);

	internal static Effect PrepareEffect()
	{
		Effect shader = Main.PixelShaderRef?.Value;
		if (shader == null || shader.IsDisposed) return null;
		// Remember an unsupported shader until the next resource reload.
		if (ReferenceEquals(shader, shaderSource) && outlineEffect?.IsDisposed != true) return outlineEffect;

		outlineEffect?.Dispose();
		outlineEffect = null;
		shaderSource = shader;
		Effect copy = null;
		try {
			copy = shader.Clone();
			if (ReferenceEquals(copy, shader)) return null;
			var passes = copy.CurrentTechnique.Passes;
			var colorOnly = passes["ColorOnly"];
			var list = PassList(passes);
			if (colorOnly == null || list == null || ReferenceEquals(list, PassList(shader.CurrentTechnique.Passes)))
				return null;
			list.Clear();
			list.Add(colorOnly);
			outlineEffect = copy;
			return outlineEffect;
		}
		catch (Exception error) {
			MobileControlsSession.Logger.Warn("NPC outline shader unavailable, using cached masks", error);
			return null;
		}
		finally {
			if (outlineEffect == null && !ReferenceEquals(copy, shader)) copy?.Dispose();
		}
	}

	private static Texture2D FallbackMask(Texture2D source)
	{
		if (!silhouettes.TryGetValue(source, out CachedSilhouette entry)) {
			int count = source.Width * source.Height;
			while (silhouettes.Count >= MaxCachedSilhouettes || cachedPixels + count > MaxCachedPixels) {
				Texture2D oldestKey = null;
				long oldestUse = long.MaxValue;
				foreach (var pair in silhouettes) {
					if (pair.Value.LastUsed < oldestUse) {
						oldestUse = pair.Value.LastUsed;
						oldestKey = pair.Key;
					}
				}
				cachedPixels -= oldestKey.Width * oldestKey.Height;
				silhouettes[oldestKey].Texture.Dispose();
				silhouettes.Remove(oldestKey);
			}
			if (pixelScratch == null || pixelScratch.Length < count) pixelScratch = new Color[count];
			source.GetData(0, null, pixelScratch, 0, count);
			for (int i = 0; i < count; i++) {
				byte alpha = pixelScratch[i].A;
				pixelScratch[i] = new Color(alpha, alpha, alpha, alpha);
			}
			Texture2D created = new Texture2D(source.GraphicsDevice, source.Width, source.Height);
			try { created.SetData(0, null, pixelScratch, 0, count); }
			catch { created.Dispose(); throw; }
			entry = new CachedSilhouette { Texture = created, LastUsed = ++silhouetteUseCounter };
			silhouettes[source] = entry;
			cachedPixels += count;
		}
		else {
			entry.LastUsed = ++silhouetteUseCounter;
		}
		return entry.Texture;
	}

	private static void DrawRim(SpriteBatch batch, Texture2D texture, NPC npc, Rectangle frame, Vector2 screenPos)
	{
		Vector2 origin = frame.Size() * .5f;
		float extraY = npc.type is 108 or 124 or 625 ? 2f : 0f;
		Vector2 position = npc.Bottom - screenPos + new Vector2(0,
			-frame.Height * npc.scale * .5f + 4f + Main.NPCAddHeight(npc) + extraY + npc.gfxOffY);
		SpriteEffects flip = npc.spriteDirection == 1 ? SpriteEffects.FlipHorizontally : SpriteEffects.None;
		Color yellow = new Color(255, 235, 60) * ((255 - npc.alpha) / 255f);
		// One world pixel around the alpha silhouette, behind the native NPC draw.
		for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) {
			if (x == 0 && y == 0) continue;
			batch.Draw(texture, position + new Vector2(x, y) * npc.scale, frame, yellow,
				npc.rotation, origin, npc.scale, flip, 0);
		}
	}

	internal static void Unload()
	{
		Clear();
		outlineEffect?.Dispose();
		outlineEffect = shaderSource = null;
	}

	internal static void Clear()
	{
		if (!Program.IsMainThread) {
			Main.QueueMainThreadAction(Clear);
			return;
		}
		foreach (CachedSilhouette entry in silhouettes.Values) entry.Texture.Dispose();
		silhouettes.Clear();
		cachedPixels = 0;
		pixelScratch = null;
	}
}
