package com.jondude1.birdnetgo.engine

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * BirdNET v2.4 (3 s of 48 kHz audio -> 6522 logits) plus the v2 location/week "range filter" model
 * (lat, lon, week -> 6522 scores). Both are the same files BirdNET-Go ships.
 */
class Classifier(context: Context) : Closeable {

    private val main: Interpreter
    private val meta: Interpreter

    private val inBuf = ByteBuffer.allocateDirect(BirdMath.WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())
    private val outBuf = ByteBuffer.allocateDirect(BirdMath.NUM_CLASSES * 4).order(ByteOrder.nativeOrder())
    private val metaIn = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
    private val metaOut = ByteBuffer.allocateDirect(BirdMath.NUM_CLASSES * 4).order(ByteOrder.nativeOrder())
    private val logits = FloatArray(BirdMath.NUM_CLASSES)
    private val scores = FloatArray(BirdMath.NUM_CLASSES)

    init {
        main = Interpreter(mapAsset(context, MAIN_MODEL), Interpreter.Options().apply { setNumThreads(2) })
        val shape = main.getOutputTensor(0).shape()
        require(shape.last() == BirdMath.NUM_CLASSES) { "Unexpected BirdNET output shape ${shape.toList()}" }
        meta = Interpreter(mapAsset(context, META_MODEL), Interpreter.Options().apply { setNumThreads(1) })
    }

    /** Raw logits for one 3 s window of samples scaled to -1..1. The returned array is reused. */
    @Synchronized
    fun predict(window: FloatArray): FloatArray {
        require(window.size == BirdMath.WINDOW_SAMPLES)
        inBuf.rewind()
        inBuf.asFloatBuffer().put(window)
        inBuf.rewind()
        outBuf.rewind()
        main.run(inBuf, outBuf)
        outBuf.rewind()
        outBuf.asFloatBuffer().get(logits)
        return logits
    }

    /** Species likelihood (0..1) for a place and BirdNET week (1..48). The returned array is reused. */
    @Synchronized
    fun rangeScores(lat: Float, lon: Float, week: Int): FloatArray {
        metaIn.rewind()
        metaIn.asFloatBuffer().put(floatArrayOf(lat, lon, week.toFloat()))
        metaIn.rewind()
        metaOut.rewind()
        meta.run(metaIn, metaOut)
        metaOut.rewind()
        metaOut.asFloatBuffer().get(scores)
        return scores
    }

    override fun close() {
        runCatching { main.close() }
        runCatching { meta.close() }
    }

    companion object {
        const val MAIN_MODEL = "models/BirdNET_GLOBAL_6K_V2.4_Model_FP32.tflite"
        const val META_MODEL = "models/BirdNET_GLOBAL_6K_V2.4_MData_Model_V2_FP16.tflite"

        private fun mapAsset(context: Context, path: String): MappedByteBuffer =
            context.assets.openFd(path).use { fd ->
                FileInputStream(fd.fileDescriptor).use { s ->
                    s.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
    }
}
