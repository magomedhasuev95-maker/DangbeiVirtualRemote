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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executor

class MainActivity : Activity() {
    private var hid: BluetoothHidDevice? = null
    private var adapter: BluetoothAdapter? = null
    private var registered = false
    private var connected: BluetoothDevice? = null
    private var volDownHeld = false
    private var volUpHeld = false
    private var pairingTriggeredByHold = false
    private lateinit var status: TextView

    // Consumer Control + keyboard reports. Projector compatibility is not guaranteed.
    private val descriptor = byteArrayOf(
        0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01,
        0x85.toByte(), 0x01, 0x15, 0x00, 0x26, 0xFF.toByte(), 0x03,
        0x19, 0x00, 0x2A, 0xFF.toByte(), 0x03, 0x75, 0x10, 0x95.toByte(), 0x01,
        0x81.toByte(), 0x00, 0xC0.toByte(),
        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01,
        0x85.toByte(), 0x02, 0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(),
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x03, 0x91.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
        0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00, 0xC0.toByte()
    )

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, plugged: Boolean) {
            registered = plugged
            runOnUiThread { setStatus(if (plugged) "HID-пульт зарегистрирован. Включи сопряжение на проекторе." else "HID-регистрация отключена") }
        }
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) connected = device
            if (state == BluetoothProfile.STATE_DISCONNECTED) connected = null
            runOnUiThread { setStatus(if (state == BluetoothProfile.STATE_CONNECTED) "Подключено к проектору" else "Состояние Bluetooth: $state") }
        }
        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val bytes = if (id.toInt() == 1) byteArrayOf(0, 0) else ByteArray(8)
            try { device?.let { hid?.replyReport(it, type, id, bytes) } } catch (_: SecurityException) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        adapter = manager.adapter
        buildUi()
        requestBtPermissions()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(22, 18, 22, 18); setBackgroundColor(0xFF101827.toInt()) }
        val title = TextView(this).apply { text = "DANGBEI\nVIRTUAL REMOTE"; textSize = 23f; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt()); setPadding(0, 8, 0, 12) }
        status = TextView(this).apply { text = "Готов к настройке"; textSize = 14f; gravity = Gravity.CENTER; setTextColor(0xFFB9D7FF.toInt()); setPadding(0, 8, 0, 16) }
        root.addView(title); root.addView(status)
        root.addView(makeButton("НАСТРОИТЬ BLUETOOTH / СОПРЯЖЕНИЕ") { startHidPairing() })
        root.addView(makeButton("⌂  HOME") { keyboard(0x4A) })
        root.addView(makeButton("F−                 MENU                 F+") { keyboard(0x29) })
        val nav = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        nav.addView(makeButton("▲") { keyboard(0x52) })
        val mid = LinearLayout(this).apply { gravity = Gravity.CENTER }
        mid.addView(makeButton("◀") { keyboard(0x50) }); mid.addView(makeButton("OK") { keyboard(0x28) }); mid.addView(makeButton("▶") { keyboard(0x4F) })
        nav.addView(mid); nav.addView(makeButton("▼") { keyboard(0x51) }); root.addView(nav)
        val vols = LinearLayout(this).apply { gravity = Gravity.CENTER }
        vols.addView(makeVolumeButton("VOL −", false))
        vols.addView(makeVolumeButton("VOL +", true))
        root.addView(vols)
        val hint = TextView(this).apply { text = "Для сопряжения зажми обе кнопки громкости одновременно"; textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFFB9D7FF.toInt()); setPadding(0, 4, 0, 8) }
        root.addView(hint)
        root.addView(makeButton("← НАЗАД") { keyboard(0x29) })
        root.addView(makeButton("NETFLIX") { consumer(0x0183) })
        root.addView(makeButton("YouTube") { consumer(0x018A) })
        root.addView(makeButton("Prime Video") { consumer(0x0194) })
        root.addView(makeButton("OPEN BROWSER") { keyboard(0x0F) })
        setContentView(root)
    }

    private fun makeButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 14f
        setOnClickListener { action() }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.setMargins(3, 3, 3, 3); layoutParams = lp
    }

    private fun makeVolumeButton(label: String, isUp: Boolean): Button = Button(this).apply {
        text = label; isAllCaps = false
        setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (isUp) volUpHeld = true else volDownHeld = true
                    if (volUpHeld && volDownHeld && !pairingTriggeredByHold) {
                        pairingTriggeredByHold = true
                        startHidPairing()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isUp) volUpHeld = false else volDownHeld = false
                    if (!pairingTriggeredByHold) consumer(if (isUp) 0x00E9 else 0x00E2)
                    if (!volUpHeld && !volDownHeld) pairingTriggeredByHold = false
                    true
                }
                else -> true
            }
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.setMargins(3, 3, 3, 3); layoutParams = lp
    }

    private fun requestBtPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val needed = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE)
                .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), 7) else getHidProxy()
        } else getHidProxy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 7 && results.all { it == PackageManager.PERMISSION_GRANTED }) getHidProxy()
        else setStatus("Нужны разрешения Bluetooth / Устройства поблизости")
    }

    private fun getHidProxy() {
        val a = adapter ?: return setStatus("Bluetooth не поддерживается")
        if (!a.isEnabled) { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return }
        a.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HID_DEVICE) { hid = proxy as BluetoothHidDevice; setStatus("Bluetooth HID готов. Нажми сопряжение.") }
            }
            override fun onServiceDisconnected(profile: Int) { hid = null; registered = false }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun startHidPairing() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { requestBtPermissions(); return }
        val a = adapter ?: return
        if (!a.isEnabled) { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return }
        val profile = hid
        if (profile == null) { getHidProxy(); setStatus("Подключаю Bluetooth HID… повтори через несколько секунд"); return }
        try {
            val sdp = BluetoothHidDeviceAppSdpSettings("Dangbei Virtual Remote", "Android HID remote", "OpenAI", descriptor, BluetoothHidDevice.SUBCLASS2_REMOTE_CONTROL)
            val ok = profile.registerApp(sdp, null, null, Executor { it.run() }, callback)
            setStatus(if (ok) "Запрос регистрации отправлен. Поднеси телефон к проектору и выбери его в Bluetooth." else "Не удалось зарегистрировать HID-пульт на этом телефоне")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300), 8)
        } catch (e: Exception) { setStatus("Ошибка Bluetooth HID: ${e.message}") }
    }

    private fun keyboard(key: Int) {
        val d = connected ?: return toast("Сначала подключи проектор через Bluetooth")
        send(2, byteArrayOf(0, 0, key.toByte(), 0, 0, 0, 0, 0)); send(2, ByteArray(8))
    }
    private fun consumer(usage: Int) {
        val d = connected ?: return toast("Сначала подключи проектор через Bluetooth")
        send(1, byteArrayOf((usage and 0xFF).toByte(), ((usage shr 8) and 0xFF).toByte())); send(1, byteArrayOf(0, 0))
    }
    private fun send(id: Int, bytes: ByteArray) { try { connected?.let { hid?.sendReport(it, id, bytes) } } catch (_: SecurityException) {} }
    private fun setStatus(s: String) { if (::status.isInitialized) status.text = s }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        try { if (registered) hid?.unregisterApp() } catch (_: Exception) {}
        try { hid?.let { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) } } catch (_: Exception) {}
        super.onDestroy()
    }
}
