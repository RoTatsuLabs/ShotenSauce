package org.koitharu.kotatsu.reader.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import androidx.appcompat.R as appcompatR

/**
 * A tinted veil with a band of light sweeping down it, drawn over each speech balloon that is being
 * translated and not over its words. It asks where the balloons are on every frame, so they stay
 * marked as the page is scrolled. It draws only and never takes a touch.
 */
class TranslateShimmerView(context: Context) : View(context) {

	private var places: () -> List<RectF> = { emptyList() }
	private val tint = context.getThemeColor(appcompatR.attr.colorPrimary)
	private val veil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(tint, 64) }
	private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = ColorUtils.setAlphaComponent(tint, 190)
		style = Paint.Style.STROKE
		strokeWidth = context.resources.displayMetrics.density * 2f
	}
	private val band = Paint(Paint.ANTI_ALIAS_FLAG)
	private val shape = LinearGradient(
		0f, 0f, 0f, 1f,
		intArrayOf(0, ColorUtils.setAlphaComponent(tint, 150), 0),
		null,
		Shader.TileMode.CLAMP,
	)
	private val matrix = Matrix()
	private val area = RectF()
	private val clip = Path()
	private val origin = IntArray(2)
	private val sweep = ValueAnimator.ofFloat(0f, 1f).apply {
		duration = SWEEP_MS
		repeatCount = ValueAnimator.INFINITE
		interpolator = LinearInterpolator()
		addUpdateListener { invalidate() }
	}

	init {
		isClickable = false
		isFocusable = false
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
		visibility = GONE
	}

	/** Starts showing the veil over whatever [where] says is being translated. */
	fun start(where: () -> List<RectF>) {
		places = where
		visibility = VISIBLE
		// With animations turned off the veil alone is shown
		if (ValueAnimator.areAnimatorsEnabled()) sweep.start()
		invalidate()
	}

	fun stop() {
		sweep.cancel()
		visibility = GONE
	}

	override fun onDetachedFromWindow() {
		sweep.cancel()
		super.onDetachedFromWindow()
	}

	override fun onDraw(canvas: Canvas) {
		super.onDraw(canvas)
		getLocationOnScreen(origin)
		val progress = sweep.animatedFraction
		for (place in places()) {
			area.set(place)
			area.offset(-origin[0].toFloat(), -origin[1].toFloat())
			if (area.isEmpty) continue
			// A balloon is an oval, so the veil is too
			canvas.drawOval(area, veil)
			canvas.drawOval(area, rim)
			if (!sweep.isRunning) continue
			val height = area.height() * BAND_SHARE
			val top = area.top - height + (area.height() + height) * progress
			matrix.setScale(1f, height)
			matrix.postTranslate(0f, top)
			shape.setLocalMatrix(matrix)
			band.shader = shape
			canvas.save()
			clip.rewind()
			clip.addOval(area, Path.Direction.CW)
			canvas.clipPath(clip)
			canvas.drawRect(area.left, top, area.right, top + height, band)
			canvas.restore()
		}
	}

	private companion object {
		const val SWEEP_MS = 1400L
		const val BAND_SHARE = 0.45f
	}
}
