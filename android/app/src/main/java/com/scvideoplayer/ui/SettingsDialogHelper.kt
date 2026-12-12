package com.scvideoplayer.ui

import android.content.Context
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.scvideoplayer.data.PlaybackStateStore
import java.util.Locale

object SettingsDialogHelper {

    fun showPlayerSettings(
        context: Context,
        store: PlaybackStateStore,
        onSaved: () -> Unit
    ) {
        val pad = (18 * context.resources.displayMetrics.density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        // 1. Double-Tap Seek Seconds (presets + custom numeric box)
        container.addView(makeSectionTitle(context, "Double-Tap Left / Right Skip (seconds)"))
        val etSeek = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.getSeekSeconds().toString())
            hint = "e.g. 5, 10, 15, 30"
        }
        container.addView(etSeek)

        val seekPresetsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 14)
        }
        listOf(5, 10, 15, 30).forEach { sec ->
            val chip = TextView(context).apply {
                text = "${sec}s"
                setPadding(24, 12, 24, 12)
                setOnClickListener { etSeek.setText(sec.toString()) }
            }
            seekPresetsRow.addView(chip)
        }
        container.addView(seekPresetsRow)

        // 2. Hold 1-Finger Anywhere Speed (1.25x .. 4.00x)
        var holdSpeedVal = store.getHoldSpeed()
        val tvHoldLabel = makeSectionTitle(
            context,
            String.format(Locale.US, "Hold Screen (1-Finger) Speed: %.2fx", holdSpeedVal)
        )
        container.addView(tvHoldLabel)
        val sbHold = SeekBar(context).apply {
            max = 55 // 1.25 + (0..55)*0.05 = 4.00
            progress = ((holdSpeedVal - 1.25f) / 0.05f).toInt().coerceIn(0, 55)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    holdSpeedVal = 1.25f + p * 0.05f
                    tvHoldLabel.text = String.format(Locale.US, "Hold Screen (1-Finger) Speed: %.2fx", holdSpeedVal)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(sbHold)

        // 3. Default Playback Speed (0.25x .. 4.00x)
        var defaultSpeedVal = store.getDefaultSpeed()
        val tvDefLabel = makeSectionTitle(
            context,
            String.format(Locale.US, "Default Playback Speed: %.2fx", defaultSpeedVal)
        )
        container.addView(tvDefLabel)
        val sbDef = SeekBar(context).apply {
            max = 75 // 0.25 + (0..75)*0.05 = 4.00
            progress = ((defaultSpeedVal - 0.25f) / 0.05f).toInt().coerceIn(0, 75)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    defaultSpeedVal = 0.25f + p * 0.05f
                    tvDefLabel.text = String.format(Locale.US, "Default Playback Speed: %.2fx", defaultSpeedVal)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(sbDef)

        // 4. Resumable Playback Toggle
        val chkResume = CheckBox(context).apply {
            text = "Resumable playback (remember position after restart / shutdown)"
            isChecked = store.isAutoResumeEnabled()
            setPadding(0, 16, 0, 12)
        }
        container.addView(chkResume)

        // 5. Default Decoder Preference
        val decoderLabels = arrayOf(
            "Auto Smart (Best for .webm & all formats)",
            "Always HW (Media3 ExoPlayer)",
            "Always HW+ (libmpv Hardware)",
            "Always SW (libmpv Software)"
        )
        var chosenDecoder = store.getPreferredDecoderPref()
        val tvDecoder = makeSectionTitle(context, "Default Decoder: ${decoderLabels[chosenDecoder]}")
        tvDecoder.setPadding(0, 10, 0, 14)
        tvDecoder.setOnClickListener {
            AlertDialog.Builder(context)
                .setTitle("Default Decoder Mode")
                .setSingleChoiceItems(decoderLabels, chosenDecoder) { d, w ->
                    chosenDecoder = w
                    tvDecoder.text = "Default Decoder: ${decoderLabels[chosenDecoder]}"
                    d.dismiss()
                }
                .show()
        }
        container.addView(tvDecoder)

        val scroll = ScrollView(context).apply { addView(container) }

        AlertDialog.Builder(context)
            .setTitle("SC Video Player Settings")
            .setView(scroll)
            .setNeutralButton("Clear Resume") { _, _ ->
                store.clearResumeHistory()
                Toast.makeText(context, "Saved playback positions cleared", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val parsedSeek = etSeek.text.toString().trim().toIntOrNull() ?: store.getSeekSeconds()
                store.setSeekSeconds(parsedSeek)
                store.setHoldSpeed(holdSpeedVal)
                store.setDefaultSpeed(defaultSpeedVal)
                store.setAutoResumeEnabled(chkResume.isChecked)
                store.setPreferredDecoderPref(chosenDecoder)
                onSaved()
            }
            .show()
    }

    fun showCustomSpeedDialog(
        context: Context,
        currentSpeed: Float,
        store: PlaybackStateStore,
        onSpeedApplied: (Float) -> Unit
    ) {
        val pad = (18 * context.resources.displayMetrics.density).toInt()
        var workingSpeed = currentSpeed.coerceIn(0.25f, 4.0f)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val tvSpeed = TextView(context).apply {
            text = String.format(Locale.US, "%.2fx", workingSpeed)
            textSize = 24f
            gravity = android.view.Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        container.addView(tvSpeed)

        val sb = SeekBar(context).apply {
            max = 75 // 0.25 to 4.00 in 0.05 steps
            progress = ((workingSpeed - 0.25f) / 0.05f).toInt().coerceIn(0, 75)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    workingSpeed = 0.25f + p * 0.05f
                    tvSpeed.text = String.format(Locale.US, "%.2fx", workingSpeed)
                    onSpeedApplied(workingSpeed)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        container.addView(sb)

        // Fine-tune +/- 0.05x + Presets row
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(0, 14, 0, 8)
        }
        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { spd ->
            val tv = TextView(context).apply {
                text = if (spd % 1.0f == 0f) "${spd.toInt()}x" else "${spd}x"
                setPadding(16, 12, 16, 12)
                setOnClickListener {
                    workingSpeed = spd
                    sb.progress = ((workingSpeed - 0.25f) / 0.05f).toInt().coerceIn(0, 75)
                    tvSpeed.text = String.format(Locale.US, "%.2fx", workingSpeed)
                    onSpeedApplied(workingSpeed)
                }
            }
            presetRow.addView(tv)
        }
        container.addView(presetRow)

        AlertDialog.Builder(context)
            .setTitle("Custom Playback Speed")
            .setView(container)
            .setNeutralButton("Set as Default") { _, _ ->
                store.setDefaultSpeed(workingSpeed)
                onSpeedApplied(workingSpeed)
                Toast.makeText(context, String.format(Locale.US, "Default speed saved: %.2fx", workingSpeed), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Reset 1.0x") { _, _ ->
                onSpeedApplied(1.0f)
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun makeSectionTitle(context: Context, title: String): TextView {
        return TextView(context).apply {
            text = title
            textSize = 14f
            setPadding(0, 10, 0, 6)
        }
    }
}
