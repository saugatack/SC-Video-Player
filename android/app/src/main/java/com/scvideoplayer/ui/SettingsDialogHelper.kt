package com.scvideoplayer.ui

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.scvideoplayer.data.PlaybackStateStore
import java.util.Locale

object SettingsDialogHelper {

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
            max = 75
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
            .setTitle("Playback Speed")
            .setView(container)
            .setNeutralButton("Set Default") { _, _ ->
                store.setDefaultSpeed(workingSpeed)
                onSpeedApplied(workingSpeed)
                Toast.makeText(context, String.format(Locale.US, "Default speed: %.2fx", workingSpeed), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("1.0x") { _, _ -> onSpeedApplied(1.0f) }
            .setPositiveButton("Done", null)
            .show()
    }

    fun showSeekTimePicker(context: Context, store: PlaybackStateStore, onUpdated: () -> Unit) {
        val pad = (18 * context.resources.displayMetrics.density).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val et = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.getSeekSeconds().toString())
            hint = "Seconds (e.g. 5, 10, 15, 30)"
        }
        box.addView(et)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 0)
        }
        listOf(5, 10, 15, 20, 30).forEach { s ->
            row.addView(TextView(context).apply {
                text = "${s}s"
                setPadding(22, 12, 22, 12)
                setOnClickListener { et.setText(s.toString()) }
            })
        }
        box.addView(row)

        AlertDialog.Builder(context)
            .setTitle("Fast Forward & Rewind Time")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val v = et.text.toString().trim().toIntOrNull() ?: store.getSeekSeconds()
                store.setSeekSeconds(v)
                onUpdated()
            }
            .show()
    }

    fun showHoldSpeedPicker(context: Context, store: PlaybackStateStore, onUpdated: () -> Unit) {
        val speeds = floatArrayOf(1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        val curIdx = speeds.indexOfFirst { kotlin.math.abs(it - store.getHoldSpeed()) < 0.05f }.coerceAtLeast(0)
        AlertDialog.Builder(context)
            .setTitle("Hold Screen (1-Finger) Speed")
            .setSingleChoiceItems(labels, curIdx) { d, w ->
                store.setHoldSpeed(speeds[w])
                onUpdated()
                d.dismiss()
            }
            .show()
    }
}
