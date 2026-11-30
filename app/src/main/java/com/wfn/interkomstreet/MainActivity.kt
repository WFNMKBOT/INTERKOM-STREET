package com.wfn.interkomstreet

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvAudioRoute: TextView
    private lateinit var btnToggle: Button
    private lateinit var switchMute: Switch
    private lateinit var tvVoxLabel: TextView
    private lateinit var seekVox: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvAudioRoute = findViewById(R.id.tvAudioRoute)
        btnToggle = findViewById(R.id.btnToggle)
        switchMute = findViewById(R.id.switchMute)
        tvVoxLabel = findViewById(R.id.tvVoxLabel)
        seekVox = findViewById(R.id.seekVox)

        requestPermissionsIfNeeded()
        updateUI()

        btnToggle.setOnClickListener {
            if (!hasPermissions()) {
                requestPermissionsIfNeeded()
                return@setOnClickListener
            }

            val intent = Intent(this, IntercomService::class.java)
            if (IntercomService.isRunning) {
                stopService(intent)
                IntercomService.isRunning = false
            } else {
                ContextCompat.startForegroundService(this, intent)
                IntercomService.isRunning = true
            }
            updateUI()
        }

        switchMute.setOnCheckedChangeListener { _, isChecked ->
            IntercomService.isMuted = isChecked
        }

        seekVox.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val threshold = if (progress < 100) 100 else progress
                IntercomService.voxThreshold = threshold
                tvVoxLabel.text = "Filter Angin / VOX Threshold: $threshold"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateUI() {
        if (IntercomService.isRunning) {
            tvStatus.text = "STATUS: TERHUBUNG (LIVE)"
            tvStatus.setTextColor(Color.parseColor("#00E676"))
            btnToggle.text = "MATIKAN INTERKOM"
            btnToggle.setBackgroundColor(Color.parseColor("#D50000"))
        } else {
            tvStatus.text = "STATUS: OFFLINE"
            tvStatus.setTextColor(Color.parseColor("#FF5252"))
            btnToggle.text = "NYALAKAN INTERKOM"
            btnToggle.setBackgroundColor(Color.parseColor("#00C853"))
        }

        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasBt = devices.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        }
        val hasWired = devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }

        tvAudioRoute.text = when {
            hasBt -> "Audio: Headset Bluetooth Terdeteksi"
            hasWired -> "Audio: Headset Kabel Terdeteksi"
            else -> "Audio: Speaker / Mic HP Bawaan"
        }
    }

    private fun hasPermissions(): Boolean {
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        return mic && bt
    }

    private fun requestPermissionsIfNeeded() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }
}
