package com.subtitlemaker.app.cut

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.HslAdjustment

/** [CutLook]의 밝기·대비·채도·선명도를 동영상 효과로(크기 키우기는 결과 크기에서 따로 한다). */
@OptIn(UnstableApi::class)
object LookEffects {
    fun of(look: CutLook): List<Effect> {
        val l = look.clamped()
        return listOfNotNull(
            // 키운 화면의 윤곽을 먼저 또렷하게 한 뒤 색을 만진다.
            if (l.sharpness != 0) Sharpen(l.sharpenAmount) else null,
            if (l.brightness != 0) Brightness(l.brightnessValue) else null,
            if (l.contrast != 0) Contrast(l.contrastValue) else null,
            if (l.saturation != 0) HslAdjustment.Builder().adjustSaturation(l.saturationValue).build() else null,
        )
    }
}

/** 윤곽 또렷하게: 위·아래·왼쪽·오른쪽 화소와의 차이를 [amount]만큼 더한다(언샤프 마스크). */
@OptIn(UnstableApi::class)
class Sharpen(private val amount: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr, amount)

    private class Program(useHdr: Boolean, private val amount: Float) : BaseGlShaderProgram(useHdr, 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT).apply {
                setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var texel = floatArrayOf(0f, 0f)

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            texel = floatArrayOf(1f / inputWidth.coerceAtLeast(1), 1f / inputHeight.coerceAtLeast(1))
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.setFloatsUniform("uTexel", texel)
                program.setFloatUniform("uAmount", amount)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """
        const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexel;
            uniform float uAmount;
            varying vec2 vTexSamplingCoord;
            void main() {
              vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
              vec3 around = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexel.x, 0.0)).rgb
                  + texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexel.x, 0.0)).rgb
                  + texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexel.y)).rgb
                  + texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexel.y)).rgb;
              vec3 sharp = c.rgb + uAmount * (c.rgb - around * 0.25);
              gl_FragColor = vec4(clamp(sharp, 0.0, 1.0), c.a);
            }
        """
    }
}
