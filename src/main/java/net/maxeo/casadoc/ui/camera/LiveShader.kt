package net.maxeo.casadoc.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.Graded

/**
 * Un filtro dell'editor di foto sull'anteprima: lo stesso cubo di colori, letto da uno shader che Android passa sulla vista. Non serve niente fra la
 * fotocamera e lo schermo, e non c'è niente da chiudere. Farlo costa qualche decimo di secondo: mai sul thread dello schermo.
 */
@RequiresApi(33)
internal class LiveShader(mood: Mood) {
    private val shader = RuntimeShader(TEXT)

    init {
        val all = listOf(Graded(Filter(mood)))
        val n = Grade.side(all)
        shader.setInputBuffer("cube", BitmapShader(sheet(Grade.cube(all), n), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            .apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
        shader.setFloatUniform("side", n.toFloat())
    }

    /** Con l'intensità [strength]: l'effetto si tiene i valori che lo shader ha adesso. */
    fun effect(strength: Float): RenderEffect {
        shader.setFloatUniform("strength", strength)
        return RenderEffect.createRuntimeShaderEffect(shader, "content")
    }

    private companion object {
        const val PER_ROW = 8

        /** Le fette del cubo una accanto all'altra, [PER_ROW] per riga, come negli shader di foto e video. */
        fun sheet(cube: IntArray, n: Int): Bitmap {
            val wide = n * PER_ROW
            val high = n * ((n + PER_ROW - 1) / PER_ROW)
            val pixels = IntArray(wide * high)
            for (b in 0 until n) for (g in 0 until n) System.arraycopy(cube, (b * n + g) * n, pixels, (b / PER_ROW * n + g) * wide + b % PER_ROW * n, n)
            return Bitmap.createBitmap(pixels, wide, high, Bitmap.Config.ARGB_8888)
        }

        const val TEXT = """
uniform shader content;
uniform shader cube;
uniform float side;
uniform float strength;
half4 main(float2 at) {
  half4 under = content.eval(at);
  float3 q = clamp(float3(under.rgb), 0.0, 1.0) * (side - 1.0);
  float low = min(floor(q.b), side - 2.0);
  float2 near = float2(mod(low, 8.0), floor(low / 8.0)) * side + q.rg + 0.5;
  float2 far = float2(mod(low + 1.0, 8.0), floor((low + 1.0) / 8.0)) * side + q.rg + 0.5;
  half3 c = mix(cube.eval(near).rgb, cube.eval(far).rgb, half(q.b - low));
  return half4(mix(under.rgb, c, half(strength)), under.a);
}"""
    }
}
