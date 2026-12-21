package org.koitharu.kotatsu.mtl.ai

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import kotlin.math.PI
import kotlin.math.abs

class PaperBubbleFinderTest {

	private class Page(val image: BufferedImage) : PageImage {
		override val width get() = image.width
		override val height get() = image.height

		override fun sample(left: Float, top: Float, scale: Float, w: Int, h: Int): IntArray {
			val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
			val g = out.createGraphics()
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
			g.scale(scale.toDouble(), scale.toDouble())
			g.translate(-left.toDouble(), -top.toDouble())
			g.drawImage(image, 0, 0, null)
			g.dispose()
			return out.getRGB(0, 0, w, h, null, 0, w)
		}
	}

	/** A page of striped artwork, so a balloon has to be told from its surroundings. */
	private fun page(draw: Graphics2D.() -> Unit): Page {
		val image = BufferedImage(800, 1200, BufferedImage.TYPE_INT_ARGB)
		val g = image.createGraphics()
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
		for (y in 0 until 1200 step 6) {
			g.color = Color(60 + (y / 12) % 60, 80, 110 + (y / 9) % 50)
			g.fillRect(0, y, 800, 6)
		}
		g.font = Font(Font.SANS_SERIF, Font.BOLD, 26)
		g.draw()
		g.dispose()
		return Page(image)
	}

	private fun area(polygon: FloatArray): Float {
		var sum = 0f
		val n = polygon.size / 2
		for (i in 0 until n) {
			val j = (i + 1) % n
			sum += polygon[i * 2] * polygon[j * 2 + 1] - polygon[j * 2] * polygon[i * 2 + 1]
		}
		return abs(sum) / 2
	}

	@Test
	fun `an oval balloon keeps its shape and loses its tail`() {
		val page = page {
			color = Color.BLACK
			fillOval(250, 400, 284, 194)
			color = Color.WHITE
			fillOval(253, 403, 278, 188)
			val tail = Path2D.Double().apply { moveTo(330.0, 580.0); lineTo(300.0, 680.0); lineTo(380.0, 585.0); closePath() }
			color = Color.BLACK
			fill(tail)
			val inner = Path2D.Double().apply { moveTo(335.0, 580.0); lineTo(305.0, 668.0); lineTo(372.0, 584.0); closePath() }
			color = Color.WHITE
			fill(inner)
			color = Color.BLACK
			drawString("HELLO THERE", 300, 490)
			drawString("FRIEND!", 330, 525)
		}
		val bubble = checkNotNull(PaperBubbleFinder.find(page, 392f, 500f))
		val oval = PI.toFloat() * 142f * 97f
		val a = area(bubble.polygon)
		assertTrue("area $a of $oval", a > oval * 0.85f && a < oval * 1.12f)
		val lowest = (0 until bubble.polygon.size / 2).maxOf { bubble.polygon[it * 2 + 1] }
		assertTrue("tail left in the outline, down to $lowest", lowest <= 594f + 12f)
	}

	@Test
	fun `a narrow balloon is not eaten away`() {
		val page = page {
			color = Color.BLACK
			fillRoundRect(150, 800, 420, 70, 40, 40)
			color = Color.WHITE
			fillRoundRect(153, 803, 414, 64, 36, 36)
			color = Color.BLACK
			drawString("A LONG ONE LINE BALLOON", 190, 846)
		}
		val bubble = checkNotNull(PaperBubbleFinder.find(page, 360f, 836f))
		assertTrue(area(bubble.polygon) > 420f * 70f * 0.8f)
	}

	@Test
	fun `a rectangular caption is traced whole`() {
		val page = page {
			color = Color.BLACK
			fillRect(100, 100, 300, 120)
			color = Color(250, 240, 200)
			fillRect(103, 103, 294, 114)
			color = Color.BLACK
			drawString("MEANWHILE...", 130, 170)
		}
		val bubble = checkNotNull(PaperBubbleFinder.find(page, 250f, 160f))
		assertTrue(area(bubble.polygon) > 300f * 120f * 0.85f)
	}

	@Test
	fun `light lettering on a dark balloon is traced`() {
		val page = page {
			color = Color.WHITE
			fillOval(300, 600, 260, 180)
			color = Color(20, 20, 35)
			fillOval(303, 603, 254, 174)
			color = Color.WHITE
			drawString("DARK ONE", 360, 690)
			drawString("HERE", 380, 725)
		}
		val bubble = checkNotNull(PaperBubbleFinder.find(page, 430f, 700f))
		val oval = PI.toFloat() * 127f * 87f
		val a = area(bubble.polygon)
		assertTrue("area $a of $oval", a > oval * 0.85f && a < oval * 1.12f)
	}

	@Test
	fun `lettering on bare artwork gives no balloon`() {
		val page = page {
			color = Color.WHITE
			drawString("BOOM", 300, 300)
		}
		assertNull(PaperBubbleFinder.find(page, 340f, 292f))
	}
}
