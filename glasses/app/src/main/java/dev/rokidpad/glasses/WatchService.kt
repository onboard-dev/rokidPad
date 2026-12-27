package dev.rokidpad.glasses

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/** Waits for the watch as a Bluetooth LE peripheral and carries out what it sends. */
@SuppressLint("MissingPermission") // checked in start()
class WatchService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val protocol = Protocol()
    private lateinit var manager: BluetoothManager
    private lateinit var power: PowerManager
    private lateinit var screen: PowerManager.WakeLock
    private var server: BluetoothGattServer? = null
    private var advertising = false

    /** The device that wrote a command. The phone also shows up as connected, but never writes. */
    private var watch: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(BluetoothManager::class.java)
        power = getSystemService(PowerManager::class.java)
        // Keys from an input method do not count as user activity, so the display is kept on here.
        screen = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "RokidPad:screen",
        ).apply { setReferenceCounted(false) }
        val channel = NotificationChannel("watch", "RokidPad", NotificationManager.IMPORTANCE_MIN)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        startForeground(
            1,
            Notification.Builder(this, "watch").setSmallIcon(R.drawable.icon).setContentTitle("RokidPad").build(),
        )
        registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        // Left over if the app was stopped while the watch was connected.
        runCatching { PadIme.restore(this) }
        runCatching { Starter.enable(this) }.onFailure { Log.w(TAG, "will not start by itself", it) }
        open()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (server == null) open() else if (!advertising) advertise()
        // Opened from the launcher: say how things are, once a fresh start has settled.
        if (intent?.getBooleanExtra(SHOW, false) == true) main.postDelayed({ overlay("RokidPad: $status") }, 700)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(radio)
        close()
        if (screen.isHeld) screen.release()
        hideOverlay.run()
        super.onDestroy()
    }

    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                BluetoothAdapter.STATE_ON -> open()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    close()
                    show("Bluetooth がオフです")
                }
            }
        }
    }

    private fun open() {
        if (server != null) return
        if (manager.adapter?.isEnabled != true) return show("Bluetooth がオフです")
        val opened = manager.openGattServer(this, gatt) ?: return show("Bluetooth を開始できません")
        server = opened
        val service = BluetoothGattService(Protocol.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                Protocol.CHARACTERISTIC,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            ),
        )
        opened.addService(service) // advertising starts in onServiceAdded
    }

    private fun close() {
        disconnected()
        runCatching { manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiser) }
        advertising = false
        runCatching { server?.close() }
        server = null
    }

    private fun advertise() {
        val le = manager.adapter?.bluetoothLeAdvertiser ?: return show("BLE の発信に対応していません")
        le.stopAdvertising(advertiser)
        le.startAdvertising(
            AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true).setTimeout(0).build(),
            AdvertiseData.Builder().addServiceUuid(ParcelUuid(Protocol.SERVICE)).build(),
            AdvertiseData.Builder().setIncludeDeviceName(true).build(),
            advertiser,
        )
    }

    private val advertiser = object : AdvertiseCallback() {
        override fun onStartSuccess(settings: AdvertiseSettings) {
            advertising = true
            if (watch == null) show("時計を待っています")
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            show("発信に失敗しました ($errorCode)")
            main.postDelayed({ if (server != null && !advertising) advertise() }, 5000)
        }
    }

    // Called on Bluetooth threads; everything else runs on the main thread.
    private val gatt = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post { if (status == BluetoothGatt.GATT_SUCCESS) advertise() else show("開始に失敗しました ($status)") }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post { if (device.address == watch) disconnected() }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            val ok = !preparedWrite && offset == 0 && value != null && characteristic.uuid == Protocol.CHARACTERISTIC
            if (responseNeeded) {
                val status = if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                server?.sendResponse(device, requestId, status, offset, null)
            }
            if (ok) main.post { received(device.address, value!!) }
        }
    }

    private fun received(address: String, packet: ByteArray) {
        if (server == null) return
        if (watch != address) {
            watch = address
            protocol.reset()
            show("時計と接続中")
            overlay("時計とつながりました")
        }
        // Checked for every packet: the firmware may have changed the input method meanwhile.
        if (!PadIme.isSelected(this)) {
            runCatching { PadIme.select(this) }.onFailure {
                Log.w(TAG, "cannot switch the input method", it)
                show("初期設定 (setup.ps1) が必要です")
                overlay("RokidPad: $status")
            }
        }
        // adb shell setprop log.tag.RokidPad VERBOSE
        if (packet.firstOrNull() != 0x10.toByte() && Log.isLoggable(TAG, Log.VERBOSE)) Log.v(TAG, packet.joinToString(" ") { "%02x".format(it) })
        val commands = protocol.parse(packet)
        if (commands.isEmpty()) return
        if (commands == listOf(Action.MUTE)) return mute() // needs no display
        val wasOff = !power.isInteractive
        // Candidates take a moment to read.
        screen.acquire(if (commands.any { it is TextCommand }) TEXT_SCREEN_ON_MS else SCREEN_ON_MS)
        // The press that lights the display up does nothing else, as nobody saw what it would hit.
        commands.forEach {
            if (wasOff && it !is TextCommand) return@forEach
            when (it) {
                is TextCommand -> type(it)
                is Move -> pointer()?.move(it.dx, it.dy)
                is Action -> perform(it, 0)
            }
        }
    }

    /** Text that is still to be typed, in order. */
    private val typing = ArrayDeque<TextCommand>()

    private fun type(command: TextCommand) {
        typing += command
        if (typing.size == 1) type(0)
    }

    private fun type(tries: Int) {
        while (typing.isNotEmpty()) {
            val command = typing.first()
            val sent = PadIme.send(command)
            // The text itself is nobody's business, so it is not logged.
            if (sent || tries == 0) Log.d(TAG, "${command.javaClass.simpleName} sent=$sent target=${PadIme.target}")
            if (sent) {
                typing.removeFirst()
            } else if (tries < 10) {
                // After connecting or waking up, the text field takes a moment to be there.
                main.postDelayed({ type(tries + 1) }, 100)
                return
            } else {
                typing.clear()
                overlay("先に入力欄を選んでください")
            }
        }
    }

    /** The pointer; if its service was switched off, that is put right for the next time. */
    private fun pointer(): Pointer? {
        if (Starter.pointer == null) {
            Log.w(TAG, "no accessibility service")
            runCatching { Starter.enable(this) }
        }
        return Starter.pointer
    }

    private fun disconnected() {
        if (watch == null) return
        watch = null
        Starter.pointer?.hide()
        runCatching { PadIme.restore(this) }
        show("時計を待っています")
    }

    private fun perform(action: Action, tries: Int) {
        val audio = getSystemService(AudioManager::class.java)
        fun volume(direction: Int) =
            audio.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
        fun media(code: Int) {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        when (action) {
            Action.UP, Action.DOWN, Action.LEFT, Action.RIGHT, Action.OK -> Starter.pointer?.hide()
            Action.CLICK_OR_OK -> return perform(if (Starter.pointer?.visible == true) Action.CLICK else Action.OK, tries)
            else -> Unit
        }
        val sent = when (action) {
            Action.CLICK -> pointer()?.click() ?: false
            Action.CLICK_OR_OK -> false // replaced above
            Action.UP -> PadIme.send(KeyEvent.KEYCODE_DPAD_UP)
            Action.DOWN -> PadIme.send(KeyEvent.KEYCODE_DPAD_DOWN)
            Action.LEFT -> PadIme.send(KeyEvent.KEYCODE_DPAD_LEFT)
            Action.RIGHT -> PadIme.send(KeyEvent.KEYCODE_DPAD_RIGHT)
            Action.OK -> PadIme.send(KeyEvent.KEYCODE_ENTER)
            Action.BACK -> PadIme.send(KeyEvent.KEYCODE_BACK)
            Action.HOME -> { home(); true }
            Action.VOLUME_UP -> { volume(AudioManager.ADJUST_RAISE); true }
            Action.VOLUME_DOWN -> { volume(AudioManager.ADJUST_LOWER); true }
            Action.MUTE -> { mute(); true }
            Action.PLAY_PAUSE -> { media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); true }
            Action.NEXT -> { media(KeyEvent.KEYCODE_MEDIA_NEXT); true }
            Action.PREVIOUS -> { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); true }
        }
        Log.d(TAG, "$action sent=$sent target=${PadIme.target}")
        // Right after connecting, the input method takes a moment to be bound.
        if (!sent && tries < 10) main.postDelayed({ if (watch != null) perform(action, tries + 1) }, 100)
    }

    /** Mutes everything but calls (on these glasses alarms go along), or unmutes it. The volume is kept. */
    private fun mute() {
        val audio = getSystemService(AudioManager::class.java)
        val muted = !audio.isStreamMute(AudioManager.STREAM_MUSIC)
        val direction = if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        for (stream in SOUNDS) {
            runCatching { audio.adjustStreamVolume(stream, direction, 0) }
                .onFailure { Log.w(TAG, "stream $stream: ${it.message}") }
        }
        Log.d(TAG, "muted=$muted")
        overlay(if (muted) "ミュートしました" else "ミュートを解除しました")
    }

    private fun home() {
        // Rokid's assistant is a window above all apps, which the launcher would open behind.
        if (PadIme.target == ASSISTANT) PadIme.send(KeyEvent.KEYCODE_BACK)
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun show(text: String) {
        Log.i(TAG, text)
        status = text
    }

    private var overlayView: TextView? = null
    private val hideOverlay = Runnable {
        overlayView?.let { getSystemService(WindowManager::class.java).removeView(it) }
        overlayView = null
    }

    /**
     * A short text over the current app. RokidPad has no screen of its own on purpose: the
     * firmware force-stops an app that had one, service included, when the next app opens.
     */
    private fun overlay(text: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView?.text == text) return // still being read
        main.removeCallbacks(hideOverlay)
        hideOverlay.run()
        val green = Color.rgb(0x40, 0xFF, 0x5E)
        val view = TextView(this).apply {
            this.text = text
            textSize = 18f
            setTextColor(green)
            setPadding(28, 12, 28, 12)
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(2, green); cornerRadius = 30f }
        }
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        )
        getSystemService(WindowManager::class.java).addView(view, layout)
        overlayView = view
        main.postDelayed(hideOverlay, 3000)
    }

    companion object {
        private const val TAG = "RokidPad"
        private const val ASSISTANT = "com.rokid.os.sprite.assistserver"
        private const val SCREEN_ON_MS = 10_000L
        private const val TEXT_SCREEN_ON_MS = 30_000L
        private const val SHOW = "show"

        /** 9 and 11 are STREAM_TTS and STREAM_ASSISTANT, which the SDK does not name. */
        private val SOUNDS = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION, 9, 11,
        )

        private var status = "起動中"

        fun start(c: Context, show: Boolean = false) {
            // Granted by setup.ps1; without it a connectedDevice service cannot work.
            if (c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                return Toast.makeText(c, "RokidPad: 初期設定 (setup.ps1) が必要です", Toast.LENGTH_LONG).show()
            }
            c.startForegroundService(Intent(c, WatchService::class.java).putExtra(SHOW, show))
        }
    }
}
