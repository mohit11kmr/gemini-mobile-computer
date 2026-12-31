package com.antigravity.mobilecomputer.service

import kotlin.math.max
import kotlin.math.roundToInt

data class PixelPoint(val x: Float, val y: Float)

data class ScaledDimensions(val width: Int, val height: Int)

object CoordinateScaler {

    fun denormalize(normX: Int, normY: Int, screenWidth: Int, screenHeight: Int): PixelPoint {
        if (screenWidth <= 0 || screenHeight <= 0) {
            return PixelPoint(0f, 0f)
        }
        val rawX = (normX / 1000.0f) * screenWidth
        val rawY = (normY / 1000.0f) * screenHeight
        val clampedX = rawX.coerceIn(0f, (screenWidth - 1).toFloat())
        val clampedY = rawY.coerceIn(0f, (screenHeight - 1).toFloat())
        return PixelPoint(clampedX, clampedY)
    }

    fun scaledBitmapSize(srcWidth: Int, srcHeight: Int, maxLongEdge: Int = 1280): ScaledDimensions {
        if (srcWidth <= 0 || srcHeight <= 0 || maxLongEdge <= 0) {
            return ScaledDimensions(max(1, srcWidth), max(1, srcHeight))
        }
        val longEdge = max(srcWidth, srcHeight)
        if (longEdge <= maxLongEdge) {
            return ScaledDimensions(srcWidth, srcHeight)
        }
        val scale = maxLongEdge.toDouble() / longEdge.toDouble()
        val targetWidth = max(1, (srcWidth * scale).roundToInt())
        val targetHeight = max(1, (srcHeight * scale).roundToInt())
        return ScaledDimensions(targetWidth, targetHeight)
    }
}
