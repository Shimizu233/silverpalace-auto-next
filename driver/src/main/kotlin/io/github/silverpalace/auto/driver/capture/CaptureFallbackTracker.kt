package io.github.silverpalace.auto.driver.capture

enum class CaptureFallbackReason {
    PERMISSION_DENIED,
    PROJECTION_STOPPED,
    NO_PROJECTION_FRAMES,
}

/**
 * Decides when falling back from MediaProjection to Accessibility screenshot should
 * surface an explicit user-facing troubleshooting warning without spamming every frame.
 */
class CaptureFallbackTracker(
    private val initialPermissionDenied: Boolean = false,
    private val activeNoFrameThreshold: Int = 3,
) {
    var inFallback: Boolean = false
        private set

    private var warnedForCurrentOutage: Boolean = false
    private var consecutiveActiveNoFrame: Int = 0
    private var sawProjectionFrame: Boolean = false

    fun onProjectionFrame() {
        sawProjectionFrame = true
        inFallback = false
        warnedForCurrentOutage = false
        consecutiveActiveNoFrame = 0
    }

    /**
     * Called whenever a frame had to be captured via Accessibility instead of MediaProjection.
     * Returns a [CaptureFallbackReason] on the first qualifying frame of an outage, or `null`
     * if already warned or if this is a transient pre-game startup frame.
     */
    fun onA11yFallback(projectionActive: Boolean, inGame: Boolean): CaptureFallbackReason? {
        if (!projectionActive) {
            inFallback = true
            consecutiveActiveNoFrame = 0
            if (warnedForCurrentOutage) return null
            warnedForCurrentOutage = true
            return if (initialPermissionDenied && !sawProjectionFrame) {
                CaptureFallbackReason.PERMISSION_DENIED
            } else {
                CaptureFallbackReason.PROJECTION_STOPPED
            }
        }
        if (!inGame) {
            return null
        }
        consecutiveActiveNoFrame++
        if (consecutiveActiveNoFrame < activeNoFrameThreshold) {
            return null
        }
        inFallback = true
        if (warnedForCurrentOutage) return null
        warnedForCurrentOutage = true
        return CaptureFallbackReason.NO_PROJECTION_FRAMES
    }

    companion object {
        fun troubleshootingMessage(reason: CaptureFallbackReason): String = when (reason) {
            CaptureFallbackReason.PERMISSION_DENIED ->
                "⚠ 未授权录屏，已降级为无障碍兜底截屏（限速约 1 秒/帧）。排障：请返回主页点击「授权录屏」并允许录制屏幕（选整个屏幕或白银之城均可）"
            CaptureFallbackReason.PROJECTION_STOPPED ->
                "⚠ 录屏通道已中断，已切换无障碍兜底截屏（约 1 秒/帧）。排障：请检查是否误关系统录屏或被系统杀后台，建议开启「电池豁免」后返回主页重新点击「授权录屏」"
            CaptureFallbackReason.NO_PROJECTION_FRAMES ->
                "⚠ 录屏持续无画面，已切换无障碍兜底截屏（约 1 秒/帧）。排障：若刚才选了「共享单个应用」，请确认选的是《白银之城》；建议返回主页关闭后重新点击「授权录屏」并选择「整个屏幕」"
        }
    }
}
