package ai.anya.companion.core.designsystem.haptic

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.swmansion.pulsar.Pulsar
import com.swmansion.pulsar.presets.PresetsWrapper
import com.swmansion.pulsar.types.CompatibilityMode

/** System-calibrated touch feedback. Notification and mascot effects use the vibration engine. */
public class AnyaHaptics(private val context: Context, private val view: View? = null) {
    private val presets: PresetsWrapper? by lazy {
        runCatching {
            val engine = Pulsar(context.applicationContext)
            if (engine.hapticSupport() == CompatibilityMode.NO_SUPPORT) null else engine.getPresets()
        }.getOrNull()
    }

    /** Plays [preset] through Pulsar; returns false when the fallback waveform should run. */
    private fun playPreset(preset: (PresetsWrapper) -> Unit): Boolean {
        val target = presets
        if (target == null) return false
        return runCatching { preset(target) }.isSuccess
    }

    private fun touch(effect: Int) {
        view?.performHapticFeedback(effect)
    }

    public fun linearTick() = selection()

    public fun buttonPress() = touch(HapticFeedbackConstants.VIRTUAL_KEY)

    public fun tick() = selection()

    public fun confirm() = touch(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )

    public fun reject() = touch(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
    )

    /**
     * Jelly bounce for the mascot's pleased wiggle: a soft lift, a pop, then two
     * decaying ticks. Uses composition primitives when the motor supports them.
     */
    public fun mascotPleased() {
        if (view != null && (!view.isHapticFeedbackEnabled || android.provider.Settings.System.getInt(
                context.contentResolver, android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1,
            ) == 0)) return
        if (playPreset { it.chirp() }) return
        val vibrator = vibratorOrNull() ?: return
        try {
            if (tryMascotComposition(vibrator)) return
            vibrate(
                timings = longArrayOf(0, 12, 28, 16, 44, 12, 58, 8),
                amplitudes = intArrayOf(0, 210, 0, 145, 0, 88, 0, 40),
            )
        } catch (_: SecurityException) {
            // Missing VIBRATE (or OEM-denied) must never crash UI navigation.
        }
    }

    /** Picker or selection-row change — the classic Android selection tick. */
    public fun selection() = touch(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
    )

    public fun success() = confirm()

    public fun error() = reject()

    public fun warning() = reject()

    public fun destructive() = touch(HapticFeedbackConstants.LONG_PRESS)

    public fun longPress() = touch(HapticFeedbackConstants.LONG_PRESS)

    /** An inbound message or alert that wants the user's attention. */
    public fun notification() {
        if (playPreset { it.chime() }) return
        vibrate(longArrayOf(0, 18, 38, 22), intArrayOf(0, 110, 0, 140))
    }

    private fun vibrate(timings: LongArray, amplitudes: IntArray) {
        val vibrator = vibratorOrNull() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (vibrator.hasAmplitudeControl()) {
                    vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
                } else {
                    vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
                }
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        } catch (_: SecurityException) {
            // Missing VIBRATE (or OEM-denied) must never crash UI navigation.
        }
    }

    private fun tryMascotComposition(vibrator: Vibrator): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val rise = VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
            val click = VibrationEffect.Composition.PRIMITIVE_CLICK
            val tick = VibrationEffect.Composition.PRIMITIVE_TICK
            val lowTick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibrationEffect.Composition.PRIMITIVE_LOW_TICK
            } else {
                null
            }
            val ids = if (lowTick != null) {
                intArrayOf(rise, click, tick, lowTick)
            } else {
                intArrayOf(rise, click, tick)
            }
            if (!vibrator.areAllPrimitivesSupported(*ids)) return false
            val composition = VibrationEffect.startComposition()
                .addPrimitive(rise, 0.5f)
                .addPrimitive(click, 1.0f, 18)
                .addPrimitive(tick, 0.55f, 40)
            if (lowTick != null) {
                composition.addPrimitive(lowTick, 0.35f, 52)
            }
            vibrator.vibrate(composition.compose())
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun vibratorOrNull(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }?.takeIf { it.hasVibrator() }
    }
}

@Composable
public fun rememberAnyaHaptics(): AnyaHaptics {
    val view = LocalView.current
    return remember(view) { AnyaHaptics(view.context.applicationContext, view) }
}
