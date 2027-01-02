package com.insta360wear.app.core.preview

import android.graphics.Bitmap
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/** One shader for live frames, movie playback, stills and offline rendering. GL-thread only. */
internal class ProjectionRenderer(external: Boolean, flipOutput: Boolean = false) {
    private val flip = if (flipOutput) -1f else 1f
    private val vertices = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).apply { position(0) }
    val transform = FloatArray(16)
    private val target = if (external) GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D
    val texture: Int
    private val program: Int
    private val position: Int
    private val matrix: Int
    private val frame: Int
    private val rotation: Int
    private val orientation: Int
    private val crop: Int
    private val gradeEnabled: Int
    private val gradeMatrix: Int
    private var previousGrade: ColorGrade? = null

    init {
        val fragment = if (external) "#extension GL_OES_EGL_image_external : require\n" +
            FRAGMENT.replace("sampler2D", "samplerExternalOES") else FRAGMENT
        val shaders = listOf(shader(GL_VERTEX_SHADER, VERTEX), shader(GL_FRAGMENT_SHADER, fragment))
        program = glCreateProgram()
        shaders.forEach { glAttachShader(program, it) }
        glLinkProgram(program)
        val status = IntArray(1)
        glGetProgramiv(program, GL_LINK_STATUS, status, 0)
        shaders.forEach { glDeleteShader(it) }
        check(status[0] == GL_TRUE) { "Projection unavailable" }
        glUseProgram(program)
        position = glGetAttribLocation(program, "aPosition")
        matrix = glGetUniformLocation(program, "uMatrix")
        frame = glGetUniformLocation(program, "uFrame")
        rotation = glGetUniformLocation(program, "uRotation")
        gradeEnabled = glGetUniformLocation(program, "uGradeEnabled")
        gradeMatrix = glGetUniformLocation(program, "uGrade")
        orientation = glGetUniformLocation(program, "uOrientation")
        crop = glGetUniformLocation(program, "uCrop")
        glUniform1i(glGetUniformLocation(program, "uTexture"), 0)
        glGenTextures(1, status, 0)
        texture = status[0]
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(target, texture)
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        check(glGetError() == GL_NO_ERROR) { "Projection unavailable" }
    }

    fun upload(image: Bitmap) {
        GLUtils.texImage2D(target, 0, image, 0)
        check(glGetError() == GL_NO_ERROR) { "Image too large for the watch" }
        Matrix.setIdentityM(transform, 0)
        Matrix.translateM(transform, 0, 0f, 1f, 0f)
        Matrix.scaleM(transform, 0, 1f, -1f, 1f)
    }

    fun draw(v: Viewport, aspect: Float, grade: ColorGrade = ColorGrade.NONE) {
        // Two physical lenses can share the export context. Select this renderer's texture explicitly.
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(target, texture)
        glUseProgram(program)
        if (previousGrade != grade) {
            glUniform1i(gradeEnabled, if (grade.active) 1 else 0)
            if (grade.active) glUniformMatrix4fv(gradeMatrix, 1, false, grade.glMatrix(), 0)
            previousGrade = grade
        }
        val kind = when {
            v.fullFrame -> 0f
            v.singleFisheye -> 7f
            v.spherical -> if (v.planet) 6f else 4f
            !v.dual -> 0f
            v.project -> if (v.planet) 5f else 3f
            v.back -> 2f
            else -> 1f
        }
        glUniformMatrix4fv(matrix, 1, false, transform, 0)
        val rect = v.crop?.takeIf { kind < 2.5f }
        if (rect == null) glUniform4f(crop, 1f, 1f, 0f, 0f)
        else glUniform4f(crop, rect.sx, rect.sy, rect.ox, -rect.oy)
        val source = when {
            rect != null -> aspect
            kind == 1f || kind == 2f -> 1f
            else -> v.ratio
        }
        glUniform4f(frame, aspect, source, kind, v.zoom)
        glUniform4f(rotation, sin(v.yaw), cos(v.yaw), sin(v.pitch), cos(v.pitch))
        // The inverse of the display rotation maps the output corners back onto the source texture.
        when (v.turn) {
            90 -> glUniform3f(orientation, flip, 0f, 1f)
            180 -> glUniform3f(orientation, flip, -1f, 0f)
            270 -> glUniform3f(orientation, flip, 0f, -1f)
            else -> glUniform3f(orientation, flip, 1f, 0f)
        }
        glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, vertices)
        glEnableVertexAttribArray(position)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun shader(type: Int, source: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val status = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
        check(status[0] == GL_TRUE)
        return shader
    }

    private companion object {
        const val VERTEX = """
            attribute vec2 aPosition;
            varying vec2 vPoint;
            uniform vec3 uOrientation;
            uniform vec4 uCrop;
            void main() {
                vec2 p = vec2(aPosition.x, aPosition.y * uOrientation.x);
                p = p * uCrop.xy + uCrop.zw;
                vPoint = mat2(uOrientation.y, uOrientation.z, -uOrientation.z, uOrientation.y) * p;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """
        // Approximate two 190° equidistant lenses. No per-model optical calibration is assumed.
        const val FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vPoint;
            uniform mat4 uMatrix;
            uniform vec4 uFrame;
            uniform vec4 uRotation;
            uniform bool uGradeEnabled;
            uniform mat4 uGrade;
            uniform sampler2D uTexture;

            vec4 sampleCamera(vec2 uv) {
                vec4 color = texture2D(uTexture, (uMatrix * vec4(uv, 0.0, 1.0)).xy);
                if (uGradeEnabled) color.rgb = (uGrade * vec4(color.rgb, 1.0)).rgb;
                return color;
            }
            vec4 lens(vec3 ray, float side) {
                float radius = length(ray.xy);
                float angle = acos(clamp(ray.z * side, -1.0, 1.0));
                vec2 p = (ray.xy / max(0.0001, radius)) * min(1.0, angle / 1.65806);
                return sampleCamera(vec2(0.5 - side * 0.25, 0.5) + vec2(side * 0.2475, 0.495) * p);
            }
            void main() {
                float aspect = uFrame.x;
                float mode = uFrame.z;
                if (mode < 2.5) {
                    float source = uFrame.y;
                    vec2 p = vPoint * max(vec2(1.0), vec2(aspect / source, source / aspect)) / uFrame.w;
                    if (max(abs(p.x), abs(p.y)) > 1.0) {
                        gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    } else {
                        vec2 uv = 0.5 + p * 0.5;
                        if (mode > 0.5) uv.x = (uv.x + mode - 1.0) * 0.5;
                        gl_FragColor = sampleCamera(uv);
                    }
                    return;
                }
                vec2 p = vPoint * vec2(aspect, 1.0) / uFrame.w;
                vec3 ray = normalize(vec3(p, 1.0));
                if (mode > 4.5 && mode < 6.5) {
                    float r2 = dot(p, p);
                    ray = vec3(2.0 * p.x, r2 - 1.0, 2.0 * p.y) / (r2 + 1.0);
                }
                ray.yz = mat2(uRotation.w, -uRotation.z, uRotation.z, uRotation.w) * ray.yz;
                ray.xz = mat2(uRotation.y, -uRotation.x, uRotation.x, uRotation.y) * ray.xz;
                if (mode > 6.5) {
                    float radius = length(ray.xy);
                    float angle = acos(clamp(ray.z, -1.0, 1.0));
                    if (angle > 1.65806) gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    else gl_FragColor = sampleCamera(0.5 + 0.495 * (ray.xy / max(0.0001, radius)) * (angle / 1.65806));
                } else if (mode == 4.0 || mode == 6.0) {
                    float longitude = dot(ray.xz, ray.xz) < 0.000001 ? 0.0 : atan(ray.x, ray.z);
                    float latitude = asin(clamp(ray.y, -1.0, 1.0));
                    gl_FragColor = sampleCamera(vec2(fract(0.5 + longitude / 6.2831853), 0.5 + latitude / 3.1415927));
                } else if (ray.z > 0.065) gl_FragColor = lens(ray, 1.0);
                else if (ray.z < -0.065) gl_FragColor = lens(ray, -1.0);
                else gl_FragColor = mix(lens(ray, -1.0), lens(ray, 1.0), smoothstep(-0.065, 0.065, ray.z));
            }
        """
    }
}
