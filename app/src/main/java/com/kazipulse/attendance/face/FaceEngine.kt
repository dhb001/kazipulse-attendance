package com.kazipulse.attendance.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

sealed class ScanFrame {
    data class Ready(val embedding: FloatArray, val faceWidthRatio: Float) : ScanFrame()
    data class Rejected(val reason: String, val hint: String) : ScanFrame()
    data class NoFace(val hint: String = "Line up your face inside the frame") : ScanFrame()
    data class Error(val message: String) : ScanFrame()
}

/** One LiteRT environment per process; it stays open (per LiteRT guidance). */
private val liteRtEnvironment: Environment by lazy { Environment.create() }

/**
 * On-device face pipeline: ML Kit detection (accurate mode, landmarks, eye-open classification) →
 * quality gate → 5-point aligned 112x112 crop + mirror → one batched MobileFaceNet inference on CPU.
 *
 * Threading contract: everything that touches the detector or CompiledModel (create, warm-up,
 * inference, close) runs on [executor]'s single thread. CameraX's analyzer is attached to that same
 * executor, so frames are processed strictly one at a time.
 */
class FaceEngine(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kazipulse-face").apply { priority = Thread.NORM_PRIORITY + 1 }
    }

    private var detector: FaceDetector? = null
    private var embedder: MobileFaceNetEmbedder? = null
    private val initTask: Future<*>
    private val closed = AtomicBoolean(false)
    private val inputBuffer = FloatArray(FaceMath.BATCH_INPUT)
    private var pixelBuffer = IntArray(0)

    init {
        initTask = executor.submit {
            val options = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.15f)
                .build()
            detector = FaceDetection.getClient(options)
            embedder = MobileFaceNetEmbedder(appContext)
        }
    }

    /** Blocks the calling (background) thread until the detector client and model are warm. */
    fun awaitReady() {
        try {
            initTask.get()
        } catch (e: ExecutionException) {
            throw IllegalStateException("Face engine failed to start", e.cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Face engine start interrupted", e)
        }
    }

    /**
     * Processes one upright frame. Must be called on [executor] (CameraX's analyzer is bound to it).
     * Returns a quality-approved, flip-averaged 192-d embedding or the reason the frame was skipped.
     */
    fun analyze(bitmap: Bitmap): ScanFrame {
        val det = detector ?: return ScanFrame.Error("Face engine is not ready")
        val emb = embedder ?: return ScanFrame.Error("Face engine is not ready")
        if (bitmap.width <= 0 || bitmap.height <= 0) return ScanFrame.NoFace()
        val faces: List<Face> = try {
            Tasks.await(det.process(InputImage.fromBitmap(bitmap, 0)))
        } catch (e: Exception) {
            return ScanFrame.Error("Face detection failed")
        }
        if (faces.isEmpty()) return ScanFrame.NoFace()
        val face = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height().toLong() }
            ?: return ScanFrame.NoFace()
        val box = face.boundingBox
        val observation = FaceObservation(
            boxLeft = box.left.toFloat(),
            boxTop = box.top.toFloat(),
            boxWidth = box.width().toFloat(),
            boxHeight = box.height().toFloat(),
            yaw = face.headEulerAngleY,
            roll = face.headEulerAngleZ,
            pitch = face.headEulerAngleX,
            leftEyeOpen = face.leftEyeOpenProbability,
            rightEyeOpen = face.rightEyeOpenProbability
        )
        when (val verdict = FaceGate.evaluate(observation, bitmap.width, bitmap.height)) {
            is GateVerdict.Reject -> return ScanFrame.Rejected(verdict.reason, verdict.hint)
            GateVerdict.Pass -> Unit
        }

        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
        val mouthLeft = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
        val mouthRight = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
        val eyes = listOfNotNull(leftEye, rightEye).sortedBy { it.x }
        val mouth = listOfNotNull(mouthLeft, mouthRight).sortedBy { it.x }
        val srcX: FloatArray
        val srcY: FloatArray
        if (eyes.size == 2 && mouth.size == 2 && nose != null) {
            srcX = floatArrayOf(eyes[0].x, eyes[1].x, nose.x, mouth[0].x, mouth[1].x)
            srcY = floatArrayOf(eyes[0].y, eyes[1].y, nose.y, mouth[0].y, mouth[1].y)
        } else {
            val fallback = FaceMath.fallbackLandmarks(
                box.left.toFloat(), box.top.toFloat(), box.width().toFloat(), box.height().toFloat()
            )
            srcX = fallback.first
            srcY = fallback.second
        }

        val width = bitmap.width
        val height = bitmap.height
        val needed = width * height
        if (pixelBuffer.size < needed) pixelBuffer = IntArray(needed)
        bitmap.getPixels(pixelBuffer, 0, width, 0, 0, width, height)
        val aligned = FaceMath.alignBatch(pixelBuffer, width, height, srcX, srcY, inputBuffer)
            ?: return ScanFrame.Error("Could not align that face")
        val features = emb.infer(aligned)
        val embedding = FaceMath.combineFlipAverage(features)
        return ScanFrame.Ready(embedding, box.width().toFloat() / width.toFloat())
    }

    /**
     * Queues buffer + model teardown on the engine thread, after any warm-up or in-flight frame.
     * The teardown task shuts the executor down when it finishes, so close() never blocks the
     * caller (Compose calls it from the main thread) and never discards its own teardown task.
     * Safe to call more than once; never touches the CompiledModel from the caller's thread.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            executor.execute {
                runCatching { embedder?.close() }
                runCatching { detector?.close() }
                embedder = null
                detector = null
                runCatching { executor.shutdown() }
            }
        } catch (e: Exception) {
            // Executor already shut down; nothing left to run.
        }
    }

    /** Single-thread-confined CompiledModel helper. Never touches Android UI classes. */
    private class MobileFaceNetEmbedder(context: Context) : AutoCloseable {
        private val model: CompiledModel
        private val inputs = mutableListOf<TensorBuffer>()
        private val outputs = mutableListOf<TensorBuffer>()

        init {
            val modelFile = stageModelAsset(context)
            val cacheDir = context.codeCacheDir
            val prefix = "mobilefacenet-"
            val cacheFile = File(cacheDir, "mobilefacenet-v1.xnnpack_cache")
            cacheDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(prefix) && f.name.endsWith(".xnnpack_cache") && f != cacheFile) f.delete()
            }
            val options = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = 2,
                    xnnPackWeightCachePath = cacheFile.path
                )
            }
            model = CompiledModel.create(modelFile.path, options, liteRtEnvironment)
            try {
                inputs += model.createInputBuffers()
                outputs += model.createOutputBuffers()
                // Warm-up on the engine thread so the first real scan doesn't pay graph setup cost.
                infer(FloatArray(FaceMath.BATCH_INPUT))
            } catch (e: Exception) {
                close()
                throw e
            }
        }

        fun infer(input: FloatArray): FloatArray {
            inputs[0].writeFloat(input)
            model.run(inputs, outputs)
            return outputs[0].readFloat()
        }

        override fun close() {
            (inputs + outputs).forEach { runCatching { it.close() } }
            inputs.clear()
            outputs.clear()
            runCatching { model.close() }
        }

        /** Maps the bundled asset once into a private file so the native heap doesn't hold a copy. */
        private fun stageModelAsset(context: Context): File {
            val version = "v1"
            val file = File(context.noBackupFilesDir, "$version-$MODEL_ASSET")
            if (file.isFile && file.length() > 0) return file
            context.noBackupFilesDir.listFiles()?.forEach { f ->
                if (f.name.endsWith("-$MODEL_ASSET")) f.delete()
            }
            val tmp = File(file.path + ".tmp")
            context.assets.open(MODEL_ASSET).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IllegalStateException("Could not stage face model")
            }
            return file
        }
    }

    companion object {
        private const val MODEL_ASSET = "mobilefacenet.tflite"
    }
}

/** Converts CameraX RGBA_8888 frames into upright ARGB bitmaps for ML Kit and alignment. */
object CameraFrames {
    fun toUprightBitmap(image: ImageProxy): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4 || rowStride < width * 4) return null
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            var offset = y * rowStride
            val rowStart = y * width
            for (x in 0 until width) {
                if (offset + 2 >= bytes.size) break
                val r = bytes[offset].toInt() and 0xFF
                val g = bytes[offset + 1].toInt() and 0xFF
                val b = bytes[offset + 2].toInt() and 0xFF
                pixels[rowStart + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                offset += 4
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val rotation = image.imageInfo.rotationDegrees
        if (rotation == 0) return bitmap
        return try {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (e: OutOfMemoryError) {
            bitmap.recycle()
            null
        }
    }
}
