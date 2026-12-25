using System;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.UI;

namespace MobileJoystick;

// Item hooks may end the caller's batch to draw with a shader, then start a desktop UI batch.
// Supply the caller's matrix inside the hook and recover its batch and clip before the next draw.
internal readonly struct MobileItemDrawing : IDisposable
{
	private readonly record struct Pass(SpriteBatch Batch, Matrix Transform, Matrix Desktop, RasterizerState Rasterizer,
		Rectangle Clip, RenderTargetBinding Target, int TargetCount);
	[ThreadStatic] private static Pass current;
	[ThreadStatic] private static bool passIntercepted;
	[ThreadStatic] private static RenderTargetBinding[] targetBuffer;
	private static bool itemPassActive;
	private readonly Pass previous;
	private readonly bool previousIntercepted;
	private readonly SpriteBatch batch;
	private readonly Matrix savedUiMatrix, transform;
	private readonly SpriteSortMode sort;
	private readonly BlendState blend;
	private readonly SamplerState sampler;
	private readonly DepthStencilState depth;
	private readonly RasterizerState rasterizer;
	private readonly Effect effect;
	private readonly Rectangle clip;
	private readonly Texture tex0, tex1, tex2, tex3;
	private readonly RenderTargetBinding savedTarget;
	private readonly int savedTargetCount;
	private readonly float inventoryScale, savedUiScale, savedUiScaleWanted;
	private readonly int savedScreenWidth, savedScreenHeight;
	private readonly Viewport viewport;

	private delegate void Begin(SpriteBatch batch, SpriteSortMode sort, BlendState blend, SamplerState sampler,
		DepthStencilState depth, RasterizerState rasterizer, Effect effect, Matrix transform);

	internal static IDisposable HookBatchBegin()
	{
		var method = typeof(SpriteBatch).GetMethod(nameof(SpriteBatch.Begin), new[] { typeof(SpriteSortMode),
			typeof(BlendState), typeof(SamplerState), typeof(DepthStencilState), typeof(RasterizerState), typeof(Effect), typeof(Matrix) });
		return new Hook(method, (Action<Begin, SpriteBatch, SpriteSortMode, BlendState, SamplerState,
			DepthStencilState, RasterizerState, Effect, Matrix>)BeginItemPass);
	}

	private static RenderTargetBinding Target(GraphicsDevice device, int count)
	{
		if (count != 1) return default;
		targetBuffer ??= new RenderTargetBinding[1];
		device.GetRenderTargetsNoAllocEXT(targetBuffer);
		var target = targetBuffer[0];
		targetBuffer[0] = default;
		return target;
	}

	private static void BeginItemPass(Begin next, SpriteBatch batch, SpriteSortMode sort, BlendState blend,
		SamplerState sampler, DepthStencilState depth, RasterizerState rasterizer, Effect effect, Matrix transform)
	{
		if (!itemPassActive && !LegacyUiTransform.HasSlidingClip && !MobileSpriteLayerLayout.HasActiveLayer && !MobileExternalUiSystem.HasActiveInnoVaultTransform) {
			next(batch, sort, blend, sampler, depth, rasterizer, effect, transform);
			return;
		}
		if (itemPassActive && current.Batch == batch) {
			passIntercepted = true;
			if (current.TargetCount <= 1) {
				var device = batch.GraphicsDevice;
				int count = device.GetRenderTargetsNoAllocEXT(null);
				var target = Target(device, count);
				if (count == current.TargetCount && target.RenderTarget == current.Target.RenderTarget
					&& target.CubeMapFace == current.Target.CubeMapFace) {
					if (transform == current.Desktop || transform == Matrix.Identity
						|| transform == Matrix.CreateScale(Main.UIScale, Main.UIScale, 1f)
						|| transform == Matrix.CreateScale(Main.UIScale)) transform = current.Transform;
					if (current.Rasterizer.ScissorTestEnable) {
						if (rasterizer?.ScissorTestEnable != true) rasterizer = current.Rasterizer;
						var clip = Rectangle.Intersect(current.Clip, device.ScissorRectangle);
						if (device.ScissorRectangle != clip) device.ScissorRectangle = clip;
					}
				}
			}
		}
		if (LegacyUiTransform.HasSlidingClip) LegacyUiTransform.KeepSlidingClip(batch, ref rasterizer);
		if (MobileSpriteLayerLayout.HasActiveLayer) MobileSpriteLayerLayout.BatchBeginning(batch, sort, rasterizer, effect);
		if (MobileExternalUiSystem.HasActiveInnoVaultTransform) MobileExternalUiSystem.TransformInnoVaultBatch(batch, ref transform);
		next(batch, sort, blend, sampler, depth, rasterizer, effect, transform);
	}

	internal MobileItemDrawing(SpriteBatch batch, Matrix? scopedTransform = null)
	{
		this.batch = batch;
		transform = Transform(batch);
		sort = Sort(batch);
		blend = Blend(batch);
		sampler = Sampler(batch);
		depth = Depth(batch);
		rasterizer = Rasterizer(batch);
		effect = BatchEffect(batch);
		GraphicsDevice device = batch.GraphicsDevice;
		clip = device.ScissorRectangle;
		tex0 = device.Textures[0];
		tex1 = device.Textures[1];
		tex2 = device.Textures[2];
		tex3 = device.Textures[3];
		viewport = device.Viewport;
		inventoryScale = Main.inventoryScale;
		savedUiScale = Main.UIScale;
		savedUiScaleWanted = Main.UIScaleWanted;
		savedScreenWidth = Main.screenWidth;
		savedScreenHeight = Main.screenHeight;
		savedUiMatrix = Main.UIScaleMatrix;
		previous = current;
		previousIntercepted = passIntercepted;
		passIntercepted = false;
		savedTargetCount = device.GetRenderTargetsNoAllocEXT(null);
		savedTarget = Target(device, savedTargetCount);
		current = new Pass(batch, scopedTransform ?? transform, previous.Batch == batch ? previous.Desktop : savedUiMatrix,
			rasterizer, clip, savedTarget, savedTargetCount);
		itemPassActive = true;
		// Boss bars may restart their shader batch using the desktop UI matrix.
		// Redirect only this batch on the same target, leaving the global UI matrix alone.
		if (!scopedTransform.HasValue) UiMatrix(null) = transform;
	}

	private static Action invalidateSpriteBatchCache;
	private static bool invalidateSpriteBatchCacheResolved;

	internal static void InvalidateSpriteBatchCache()
	{
		if (!invalidateSpriteBatchCacheResolved) {
			Action action = AppContext.GetData("MobileLauncher.InvalidateSpriteBatchCache") as Action;
			if (action != null) {
				invalidateSpriteBatchCache = action;
				invalidateSpriteBatchCacheResolved = true;
			}
		}
		invalidateSpriteBatchCache?.Invoke();
	}

	internal static void ResetSpriteBatchCacheLookup()
	{
		invalidateSpriteBatchCache = null;
		invalidateSpriteBatchCacheResolved = false;
	}

	public void Dispose()
	{
		bool intercepted = passIntercepted;
		current = previous;
		itemPassActive = previous.Batch != null;
		passIntercepted = previousIntercepted || intercepted;
		Main.screenWidth = savedScreenWidth;
		Main.screenHeight = savedScreenHeight;
		// The public setter also changes the slider preference and clamps the rendering scale.
		UiScaleWanted(null) = savedUiScaleWanted;
		UiScaleUsed(null) = savedUiScale;
		UiMatrix(null) = savedUiMatrix;
		Main.inventoryScale = inventoryScale;
		GraphicsDevice device = batch.GraphicsDevice;
		int activeTargetCount = device.GetRenderTargetsNoAllocEXT(null);
		var activeTarget = Target(device, activeTargetCount);
		bool targetChanged = savedTargetCount <= 1 && (activeTargetCount != savedTargetCount
			|| activeTarget.RenderTarget != savedTarget.RenderTarget || activeTarget.CubeMapFace != savedTarget.CubeMapFace);
		var activeViewport = device.Viewport;
		bool sameViewport = activeViewport.Bounds == viewport.Bounds && activeViewport.MinDepth == viewport.MinDepth
			&& activeViewport.MaxDepth == viewport.MaxDepth;
		bool texturesChanged = device.Textures[0] != tex0 || device.Textures[1] != tex1
			|| device.Textures[2] != tex2 || device.Textures[3] != tex3;
		bool active = Begun(batch);
		if (active && !intercepted && !targetChanged && !texturesChanged
			&& Sort(batch) == sort && Blend(batch) == blend && Sampler(batch) == sampler
			&& Depth(batch) == depth && Rasterizer(batch) == rasterizer && BatchEffect(batch) == effect
			&& Transform(batch) == transform && sameViewport && device.ScissorRectangle == clip) return;
		if (active) batch.End();
		if (targetChanged) device.SetRenderTarget(savedTargetCount == 1 ? savedTarget.RenderTarget as RenderTarget2D : null);
		if (!sameViewport || targetChanged) device.Viewport = viewport;
		device.ScissorRectangle = clip;
		device.Textures[0] = tex0;
		device.Textures[1] = tex1;
		device.Textures[2] = tex2;
		device.Textures[3] = tex3;
		// Custom item shaders can leave SpriteBatchFastPathPatch's cached effect/transform stale.
		InvalidateSpriteBatchCache();
		batch.Begin(sort, blend, sampler, depth, rasterizer, effect, transform);
	}

	internal static void RestartWithTransform(SpriteBatch batch, Matrix matrix, RasterizerState rasterOverride = null, Rectangle? clip = null)
	{
		var sort = Sort(batch);
		var blend = Blend(batch);
		var sampler = Sampler(batch);
		var depth = Depth(batch);
		var rasterizer = Rasterizer(batch);
		var effect = BatchEffect(batch);
		batch.End();
		if (clip is { } bounds) batch.GraphicsDevice.ScissorRectangle = bounds;
		batch.Begin(sort, blend, sampler, depth, rasterOverride ?? rasterizer, effect, matrix);
	}

	internal static void DrawSlot(SpriteBatch batch, ref Item item, int context, Vector2 position, Color color = default)
	{
		using var state = new MobileItemDrawing(batch);
		ItemSlot.Draw(batch, ref item, context, position, color);
	}

	internal static void DrawIcon(Item item, int context, SpriteBatch batch, Vector2 center, float scale, float limit, Color color)
	{
		using var state = new MobileItemDrawing(batch);
		ItemSlot.DrawItemIcon(item, context, batch, center, scale, limit, color);
	}

	[UnsafeAccessor(UnsafeAccessorKind.StaticField, Name = "_uiScaleWanted")]
	private static extern ref float UiScaleWanted(Main unused);
	[UnsafeAccessor(UnsafeAccessorKind.StaticField, Name = "_uiScaleUsed")]
	internal static extern ref float UiScaleUsed(Main unused);
	[UnsafeAccessor(UnsafeAccessorKind.StaticField, Name = "_uiScaleMatrix")]
	internal static extern ref Matrix UiMatrix(Main unused);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "beginCalled")]
	internal static extern ref bool Begun(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "sortMode")]
	internal static extern ref SpriteSortMode Sort(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "blendState")]
	internal static extern ref BlendState Blend(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "samplerState")]
	internal static extern ref SamplerState Sampler(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "depthStencilState")]
	internal static extern ref DepthStencilState Depth(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "rasterizerState")]
	internal static extern ref RasterizerState Rasterizer(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "customEffect")]
	internal static extern ref Effect BatchEffect(SpriteBatch batch);
	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "transformMatrix")]
	internal static extern ref Matrix Transform(SpriteBatch batch);
}
