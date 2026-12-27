package com.quint.docscanner.acceptance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * The icon of the app, in the shapes home screens cut it to. All positions are on the grid of an
 * adaptive icon: 108 wide and high, of which a home screen shows at most the 72 in the middle.
 */
@RunWith(AndroidJUnit4::class)
class IconWalkthroughTest {
    private val context = RuntimeEnvironment.getApplication()
    private val icons = mapOf(
        "icon" to context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable,
        "icon-round" to context.getDrawable(R.mipmap.ic_launcher_round) as AdaptiveIconDrawable
    )

    @Test
    fun theIcon_showsTheMotifInItsColours() = icons.forEach { (name, icon) ->
        val image = render { icon.background.drawOn(it); icon.foreground.drawOn(it) }

        assertMotif(name) { x, y -> image.at(x, y) }
    }

    @Test
    fun everyIconShape_keepsTheWholeMotif() = icons.forEach { (name, icon) ->
        val motif = render { icon.foreground.drawOn(it) }

        // Android promises that every shape keeps the circle with a radius of 33 around the centre.
        val farthest = motif.positions().filter { (x, y) -> Color.alpha(motif.at(x, y)) > 0 }
            .maxOf { (x, y) -> hypot(x - 54, y - 54) }
        assertTrue("$name reaches $farthest", farthest in 30f..33f)

        SHAPES.forEach { (shape, path) ->
            saveImage("$name-$shape", render { canvas ->
                canvas.withClip(path) { icon.background.drawOn(this); icon.foreground.drawOn(this) }
            })
        }
    }

    @Test
    fun theTintedIcon_hasTheSameShapes() = icons.forEach { (name, icon) ->
        val motif = render { icon.foreground.drawOn(it) }
        val tinted = render { icon.monochrome!!.drawOn(it) }

        assertTrue(name, motif.positions().all { (x, y) ->
            Color.alpha(motif.at(x, y)) == Color.alpha(tinted.at(x, y))
        })

        val single = icon.monochrome!!.mutate().apply { setTint(0xFF31434D.toInt()) }
        saveImage("$name-tinted", render { canvas ->
            canvas.withClip(SHAPES.getValue("circle")) {
                drawColor(0xFFA9CBDD.toInt())
                single.drawOn(this)
            }
        })
    }

    @Test
    fun theFixedSizeImages_showTheMotifToo() {
        val sizes = mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
        sizes.forEach { (density, size) ->
            // The square plate covers 40 of 48 units and the round one 46, both show 72 of the grid.
            mapOf("ic_launcher" to 40f, "ic_launcher_round" to 46f).forEach { (file, plate) ->
                val name = "$density/$file"
                val image = BitmapFactory.decodeFile("src/main/res/mipmap-$name.webp")
                assertEquals(name, size to size, image.width to image.height)
                assertEquals(name, 0, Color.alpha(image[0, 0]))

                val scale = size / 48f * plate / 72
                assertMotif(name) { x, y ->
                    image[(size / 2f + (x - 54) * scale).toInt(), (size / 2f + (y - 54) * scale).toInt()]
                }
            }
        }
    }

    /** Checks a point inside each shape of the motif and some between them. */
    private fun assertMotif(name: String, colorAt: (Float, Float) -> Int) {
        val points = mapOf(
            "corner at the top left" to Triple(34.5f, 34.5f, AMBER),
            "its end" to Triple(46f, 34.5f, AMBER),
            "corner at the bottom left" to Triple(34.5f, 73.5f, AMBER),
            "corner at the bottom right" to Triple(73.5f, 73.5f, AMBER),
            "folded corner" to Triple(71f, 37f, PAPER),
            "sheet" to Triple(54f, 58f, PAPER),
            "gap at the fold" to Triple(62f, 46f, INK),
            "gap on the left" to Triple(34.5f, 54f, INK),
            "gap at the bottom" to Triple(54f, 74f, INK),
            "edge" to Triple(54f, 22f, INK)
        )
        points.forEach { (part, point) ->
            val (x, y, expected) = point
            val actual = colorAt(x, y)
            assertTrue(
                "$name, $part: ${Integer.toHexString(actual)}",
                listOf(Color::alpha, Color::red, Color::green, Color::blue)
                    .all { abs(it(actual) - it(expected)) <= 6 }
            )
        }
    }

    /** Draws on the grid, with [SCALE] pixels per unit. */
    private fun render(draw: (Canvas) -> Unit): Bitmap = createBitmap(GRID * SCALE, GRID * SCALE).also { image ->
        Canvas(image).withScale(SCALE.toFloat(), SCALE.toFloat()) { draw(this) }
    }

    private fun Drawable.drawOn(canvas: Canvas) {
        setBounds(0, 0, GRID, GRID)
        draw(canvas)
    }

    private fun Bitmap.at(x: Float, y: Float): Int = this[(x * SCALE).toInt(), (y * SCALE).toInt()]

    /** The centres of all pixels. */
    private fun Bitmap.positions(): Sequence<Pair<Float, Float>> = sequence {
        for (y in 0 until height) for (x in 0 until width) yield((x + 0.5f) / SCALE to (y + 0.5f) / SCALE)
    }

    private fun saveImage(name: String, image: Bitmap) {
        val target = File("build/acceptance/$name.png").apply { parentFile?.mkdirs() }
        target.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val GRID = 108
        const val SCALE = 5
        const val INK = 0xFF2B4A5E.toInt()
        const val AMBER = 0xFFE3A02C.toInt()
        const val PAPER = 0xFFF6F0E2.toInt()

        val SHAPES = mapOf(
            "circle" to Path().apply { addCircle(54f, 54f, 36f, Path.Direction.CW) },
            "squircle" to Path().apply {
                for (degree in 0 until 360) {
                    val angle = Math.toRadians(degree.toDouble())
                    val x = 54 + 36 * roundedOff(cos(angle))
                    val y = 54 + 36 * roundedOff(sin(angle))
                    if (degree == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            },
            "rounded-square" to Path().apply { addRoundRect(18f, 18f, 90f, 90f, 12f, 12f, Path.Direction.CW) }
        )

        /** Turns the points of a circle into those of a squircle. */
        fun roundedOff(value: Double): Float = (sign(value) * abs(value).pow(0.5)).toFloat()
    }
}
