package com.wfn.interkomstreet

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.net.*
import kotlin.concurrent.thread

class IntercomService : Service() {

    companion object {
        const val PORT = 50005
        const val SAMPLE_RATE = 16000
        var isRunning = false
        var isMuted = false
        var voxThreshold = 500
    }

    private var socket: DatagramSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var audioManager: AudioManager? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, "interkom_street_channel")
            .setContentTitle("INTERKOM STREET Aktif")
            .setContentText("Saluran grup lokal menyala (Hands-Free)...")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(1, notification)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "InterkomStreet::WakeLock")
        wakeLock?.acquire(10 * 60 * 60 * 1000L)

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wm.createMulticastLock("InterkomStreet::MulticastLock")
        multicastLock?.setReferenceCounted(true)
        multicastLock?.acquire()

        setupAudioRouting()
        startIntercomThreads()
    }

    private fun setupAudioRouting() {
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
        if (audioManager?.isBluetoothScoAvailableOffCall == true) {
            audioManager?.startBluetoothSco()
            audioManager?.isBluetoothScoOn = true
        }
    }

    private fun startIntercomThreads() {
        isRunning = true
        val minBufSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        socket = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(PORT))
        }

        // THREAD 1: REKAM MIC & KIRIM BROADCAST KE GRUP
        thread(start = true) {
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBufSize
            )

            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(recorder.audioSessionId)?.enabled = true
            }
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(recorder.audioSessionId)?.enabled = true
            }

            val buffer = ByteArray(1024)
            recorder.startRecording()

            while (isRunning) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0 && !isMuted) {
                    if (hasVoiceActivity(buffer, read)) {
                        try {
                            val broadcastAddr = getBroadcastAddress()
                            val packet = DatagramPacket(buffer, read, broadcastAddr, PORT)
                            socket?.send(packet)
                        } catch (_: Exception) {}
                    }
                }
            }
            recorder.stop()
            recorder.release()
        }

        // THREAD 2: TERIMA SUARA DARI ANGGOTA GRUP & PUTAR KE HEADSET
        thread(start = true) {
            val player = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                minBufSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            player.play()

            val recvBuffer = ByteArray(1024)
            val localIps = getLocalIpAddresses()

            while (isRunning) {
                try {
                    val packet = DatagramPacket(recvBuffer, recvBuffer.size)
                    socket?.receive(packet)
                    if (!localIps.contains(packet.address.hostAddress)) {
                        player.write(packet.data, 0, packet.length)
                    }
                } catch (_: Exception) {}
            }
            player.stop()
            player.release()
        }
    }

    private fun hasVoiceActivity(buffer: ByteArray, length: Int): Boolean {
        var sum = 0L
        for (i in 0 until length step 2) {
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
            sum += kotlin.math.abs(sample.toInt())
        }
        val avg = sum / (length / 2)
        return avg > voxThreshold
    }

    private fun getBroadcastAddress(): InetAddress {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            if (networkInterface.isLoopback || !networkInterface.isUp) continue
            for (address in networkInterface.interfaceAddresses) {
                val broadcast = address.broadcast
                if (broadcast != null) return broadcast
            }
        }
        return InetAddress.getByName("255.255.255.255")
    }

    private fun getLocalIpAddresses(): Set<String> {
        val ips = mutableSetOf<String>()
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val ni = interfaces.nextElement()
            val addresses = ni.inetAddresses
            while (addresses.hasMoreElements()) {
                addresses.nextElement().hostAddress?.let { ips.add(it) }
            }
        }
        return ips
    }

    override fun onDestroy() {
        isRunning = false
        socket?.close()
        audioManager?.stopBluetoothSco()
        audioManager?.isBluetoothScoOn = false
        audioManager?.mode = AudioManager.MODE_NORMAL
        if (multicastLock?.isHeld == true) multicastLock?.release()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "interkom_street_channel",
                "INTERKOM STREET Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
