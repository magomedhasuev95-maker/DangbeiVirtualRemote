package com.example.dangbeiremote

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executor

class MainActivity : Activity() {

    private var adapter: BluetoothAdapter? = null
    private var hid: BluetoothHidDevice? = null
    private var registered = false
    private var connected: BluetoothDevice? = null
    private var profileRequested = false

    private var volDownHeld = false
    private var volUpHeld = false
    private var pairingTriggeredByHold = false

    private lateinit var status: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    /*
     * HID report descriptor:
     * Report ID 1 = Consumer Control (16-bit usage)
     * Report ID 2 = Keyboard (8-byte keyboard input report)
     */
    private val reportDescriptor = byteArrayOf(
        0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01,
        0x85.toByte(), 0x01, 0x15, 0x00, 0x26, 0xFF.toByte(), 0x03,
        0x19, 0x00, 0x2A, 0xFF.toByte(), 0x03, 0x75, 0x10, 0x95.toByte(), 0x01,
        0x81.toByte(), 0x00, 0xC0.toByte(),

        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01,
        0x85.toByte(), 0x02, 0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(),
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05,
        0x91.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x03, 0x91.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
        0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00, 0xC0.toByte()
    )

    private val hidCallback = object : BluetoothHidDevice.Callback() {

        override fun onAppStatusChanged(device: BluetoothDevice?, plugged: Boolean) {
            registered = plugged
            runOnUiThread {
                setStatus(
                    if (plugged) {
                        "HID-пульт зарегистрирован. Теперь выбери телефон в Bluetooth проектора."
                    } else {
                        "Регистрация HID отключена."
                    }
                )
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> connected = device
                BluetoothProfile.STATE_DISCONNECTED -> connected = null
            }

            runOnUiThread {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> setStatus("Подключено к проектору. Пульт готов.")
                    BluetoothProfile.STATE_DISCONNECTED -> setStatus("Связь с проектором отключена.")
                    BluetoothProfile.STATE_CONNECTING -> setStatus("Подключение к проектору…")
                    BluetoothProfile.STATE_DISCONNECTING -> setStatus("Отключение от проектора…")
                    else -> setStatus("Состояние Bluetooth: $state")
                }
            }
        }

        override fun onGetReport(
            device: BluetoothDevice?,
            type: Byte,
            id: Byte,
            bufferSize: Int
        ) {
            val report = when (id.toInt() and 0xFF) {
                1 -> ByteArray(2)
                2 -> ByteArray(8)
                else -> ByteArray(0)
            }

            try {
                if (device != null && report.isNotEmpty()) {
                    hid?.replyReport(device, type, id, report)
                }
            } catch (_: SecurityException) {
                runOnUiThread { setStatus("Нет разрешения Bluetooth CONNECT.") }
            } catch (_: Exception) {
                // Устройство могло отключиться во время запроса отчёта.
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        adapter = manager.adapter

        buildUi()
        requestBluetoothPermissions()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(0xFF101827.toInt())
        }

        val title = TextView(this).apply {
            text = "DANGBEI\nVIRTUAL REMOTE"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 8, 0, 12)
        }

        status = TextView(this).apply {
            text = "Подготовка Bluetooth…"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFB9D7FF.toInt())
            setPadding(0, 8, 0, 16)
        }

        root.addView(title)
        root.addView(status)

        root.addView(makeButton("НАСТРОИТЬ BLUETOOTH / СОПРЯЖЕНИЕ") {
            startHidPairing()
        })

        root.addView(makeButton("⌂  HOME") { sendKeyboardKey(0x4A) })
        root.addView(makeButton("MENU") { sendKeyboardKey(0x65) })

        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        navigation.addView(makeButton("▲") { sendKeyboardKey(0x52) })

        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        middle.addView(makeButton("◀") { sendKeyboardKey(0x50) }, equalButtonParams())
        middle.addView(makeButton("OK") { sendKeyboardKey(0x28) }, equalButtonParams())
        middle.addView(makeButton("▶") { sendKeyboardKey(0x4F) }, equalButtonParams())

        navigation.addView(middle)
        navigation.addView(makeButton("▼") { sendKeyboardKey(0x51) })
        root.addView(navigation)

        val volumeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        volumeRow.addView(makeVolumeButton("VOL −", false), equalButtonParams())
        volumeRow.addView(makeVolumeButton("VOL +", true), equalButtonParams())
        root.addView(volumeRow)

        val hint = TextView(this).apply {
            text = "Для режима сопряжения зажми обе кнопки громкости одновременно."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFB9D7FF.toInt())
            setPadding(0, 6, 0, 10)
        }
        root.addView(hint)

        root.addView(makeButton("← НАЗАД") { sendKeyboardKey(0x29) })
        root.addView(makeButton("PLAY / PAUSE") { sendConsumerUsage(0x00CD) })
        root.addView(makeButton("MUTE") { sendConsumerUsage(0x00E2) })
        root.addView(makeButton("БРАУЗЕР") { sendConsumerUsage(0x0195) })

        setContentView(root)
    }

    private fun equalButtonParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            setMargins(3, 3, 3, 3)
        }
    }

    private fun makeButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setOnClickListener { action() }

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(3, 3, 3, 3)
            }
        }
    }

    private fun makeVolumeButton(label: String, isUp: Boolean): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false

            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        if (isUp) {
                            volUpHeld = true
                        } else {
                            volDownHeld = true
                        }

                        if (volUpHeld && volDownHeld && !pairingTriggeredByHold) {
                            pairingTriggeredByHold = true
                            startHidPairing()
                        }
                        true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (isUp) {
                            volUpHeld = false
                        } else {
                            volDownHeld = false
                        }

                        if (!pairingTriggeredByHold) {
                            sendConsumerUsage(if (isUp) 0x00E9 else 0x00EA)
                        }

                        if (!volUpHeld && !volDownHeld) {
                            pairingTriggeredByHold = false
                        }
                        true
                    }

                    else -> true
                }
            }

            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                setMargins(3, 3, 3, 3)
            }
        }
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val required = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )

            val missing = required.filter {
                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }

            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), REQUEST_BLUETOOTH_PERMISSIONS)
            } else {
                getHidProxy()
            }
        } else {
            getHidProxy()
        }
    }

    @Deprecated("Deprecated in Android API; retained for compatibility with this Activity")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == REQUEST_BLUETOOTH_PERMISSIONS) {
            val allGranted = grantResults.isNotEmpty() &&
                grantResults.all { it == PackageManager.PERMISSION_GRANTED }

            if (allGranted) {
                getHidProxy()
            } else {
                setStatus("Разреши Bluetooth CONNECT и ADVERTISE в настройках приложения.")
            }
        }
    }

    private fun getHidProxy() {
        val bluetoothAdapter = adapter
        if (bluetoothAdapter == null) {
            setStatus("Этот телефон не поддерживает Bluetooth.")
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            setStatus("Bluetooth HID Device требует Android 9 или новее.")
            return
        }

        if (!hasBluetoothConnectPermission()) {
            requestBluetoothPermissions()
            return
        }

        try {
            if (!bluetoothAdapter.isEnabled) {
                setStatus("Включи Bluetooth и снова нажми настройку.")
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            }

            if (profileRequested || hid != null) {
                return
            }

            profileRequested = true
            val accepted = bluetoothAdapter.getProfileProxy(
                this,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(
                        profile: Int,
                        proxy: BluetoothProfile
                    ) {
                        profileRequested = false

                        if (profile == BluetoothProfile.HID_DEVICE) {
                            hid = proxy as? BluetoothHidDevice
                            setStatus(
                                if (hid != null) {
                                    "Bluetooth HID готов. Нажми «Настроить Bluetooth»."
                                } else {
                                    "Телефон не предоставил профиль Bluetooth HID."
                                }
                            )
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) {
                        if (profile == BluetoothProfile.HID_DEVICE) {
                            hid = null
                            registered = false
                            connected = null
                            profileRequested = false
                            setStatus("Служба Bluetooth HID отключена.")
                        }
                    }
                },
                BluetoothProfile.HID_DEVICE
            )

            if (!accepted) {
                profileRequested = false
                setStatus("Не удалось открыть профиль Bluetooth HID на этом телефоне.")
            }
        } catch (e: SecurityException) {
            profileRequested = false
            setStatus("Нет разрешения Bluetooth CONNECT.")
        } catch (e: Exception) {
            profileRequested = false
            setStatus("Ошибка Bluetooth: ${e.message}")
        }
    }

    private fun startHidPairing() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            setStatus("Для Bluetooth HID нужен Android 9 или новее.")
            return
        }

        if (!hasBluetoothConnectPermission()) {
            requestBluetoothPermissions()
            return
        }

        val bluetoothAdapter = adapter
        if (bluetoothAdapter == null) {
            setStatus("Bluetooth не поддерживается.")
            return
        }

        try {
            if (!bluetoothAdapter.isEnabled) {
                setStatus("Сначала включи Bluetooth.")
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            }

            val hidDevice = hid
            if (hidDevice == null) {
                getHidProxy()
                setStatus("Подключаю службу HID. Подожди несколько секунд и повтори.")
                return
            }

            if (registered) {
                makePhoneDiscoverable()
                setStatus("HID уже зарегистрирован. Теперь выбери телефон в Bluetooth проектора.")
                return
            }

            val sdpSettings = BluetoothHidDeviceAppSdpSettings(
                "Dangbei Virtual Remote",
                "Android Bluetooth HID Remote",
                "Virtual Remote",
                BluetoothHidDevice.SUBCLASS2_REMOTE_CONTROL,
                reportDescriptor
            )

            val accepted = hidDevice.registerApp(
                sdpSettings,
                null,
                null,
                mainExecutor,
                hidCallback
            )

            if (accepted) {
                setStatus("Запрос регистрации отправлен. Ожидаю подтверждение Bluetooth HID…")
                makePhoneDiscoverable()
            } else {
                setStatus("Телефон отклонил регистрацию HID-пульта.")
            }
        } catch (e: SecurityException) {
            setStatus("Нет разрешения Bluetooth. Проверь разрешения приложения.")
        } catch (e: Exception) {
            setStatus("Ошибка регистрации HID: ${e.message}")
        }
    }

    private fun makePhoneDiscoverable() {
        try {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            }
            startActivity(intent)
        } catch (e: SecurityException) {
            setStatus("Не удалось включить обнаружение Bluetooth: нет разрешения.")
        } catch (e: Exception) {
            setStatus("Ошибка режима обнаружения: ${e.message}")
        }
    }

    private fun sendKeyboardKey(keyCode: Int) {
        if (!ensureConnected()) return

        val pressed = byteArrayOf(
            0, 0, keyCode.toByte(), 0, 0, 0, 0, 0
        )
        sendHidReport(REPORT_ID_KEYBOARD, pressed)

        // Отправляем отпускание чуть позже, чтобы проектор успел принять нажатие.
        mainHandler.postDelayed({
            if (connected != null) {
                sendHidReport(REPORT_ID_KEYBOARD, ByteArray(8))
            }
        }, KEY_RELEASE_DELAY_MS)
    }

    private fun sendConsumerUsage(usage: Int) {
        if (!ensureConnected()) return

        val pressed = byteArrayOf(
            (usage and 0xFF).toByte(),
            ((usage shr 8) and 0xFF).toByte()
        )
        sendHidReport(REPORT_ID_CONSUMER, pressed)

        mainHandler.postDelayed({
            if (connected != null) {
                sendHidReport(REPORT_ID_CONSUMER, byteArrayOf(0, 0))
            }
        }, KEY_RELEASE_DELAY_MS)
    }

    private fun ensureConnected(): Boolean {
        if (connected == null || !registered || hid == null) {
            toast("Сначала подключи телефон к проектору через Bluetooth.")
            return false
        }
        return true
    }

    private fun sendHidReport(reportId: Int, data: ByteArray) {
        val device = connected ?: return
        val hidDevice = hid ?: return

        try {
            val sent = hidDevice.sendReport(device, reportId, data)
            if (!sent) {
                setStatus("Проектор не принял команду. Проверь Bluetooth-соединение.")
            }
        } catch (_: SecurityException) {
            setStatus("Нет разрешения Bluetooth CONNECT.")
        } catch (e: Exception) {
            setStatus("Ошибка отправки команды: ${e.message}")
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) {
            status.text = message
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)

        try {
            if (registered && hasBluetoothConnectPermission()) {
                hid?.unregisterApp()
            }
        } catch (_: Exception) {
        }

        try {
            hid?.let { hidDevice ->
                val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                manager.adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice)
            }
        } catch (_: Exception) {
        }

        hid = null
        connected = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_BLUETOOTH_PERMISSIONS = 7
        private const val REPORT_ID_CONSUMER = 1
        private const val REPORT_ID_KEYBOARD = 2
        private const val KEY_RELEASE_DELAY_MS = 60L
    }
}
