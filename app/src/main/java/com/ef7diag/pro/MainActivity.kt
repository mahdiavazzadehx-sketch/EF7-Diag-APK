package com.ef7diag.pro

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import android.graphics.Color
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var values: TextView
    private val adapter by lazy { BluetoothAdapter.getDefaultAdapter() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        requestBtPermission()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(Color.rgb(16, 24, 39))
        }
        fun text(s: String, size: Float, color: Int = Color.WHITE): TextView =
            TextView(this).apply {
                text = s
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
            }

        page.addView(text("EF7 DIAG PRO", 26f))
        page.addView(text("سمند EF7 دوگانه‌سوز · Bosch ME7.4.9", 14f, Color.LTGRAY))
        status = text("وضعیت: قطع", 17f, Color.YELLOW)
        page.addView(status)

        page.addView(Button(this).apply {
            text = "اتصال به OBDII"
            setOnClickListener { connectToObd() }
        })

        values = text("RPM: —     سرعت: — km/h\nدمای آب: — °C     ولتاژ: — V\nدریچه گاز: — %     MAP: — kPa", 18f)
        page.addView(values)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = "خواندن خطا"
            setOnClickListener { send("03") }
        }, LinearLayout.LayoutParams(0, -2, 1f))

        row.addView(Button(this).apply {
            text = "پاک‌کردن خطا"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("پاک‌کردن خطاها؟")
                    .setMessage("این کار ممکن است داده‌های Freeze Frame و آمادگی آلایندگی را پاک کند. فقط پس از ثبت کدها ادامه دهید.")
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("پاک کن") { _, _ -> send("04") }
                    .show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))

        page.addView(row)

        page.addView(Button(this).apply {
            text = "شروع اطلاعات زنده"
            setOnClickListener { startPolling() }
        })

        page.addView(Button(this).apply {
            text = "توقف اطلاعات زنده"
            setOnClickListener { polling = false }
        })

        page.addView(text("گزارش ارتباط", 18f))
        log = text("برای اتصال، ابتدا آداپتور OBDII را از تنظیمات بلوتوث گوشی Pair کنید.", 13f, Color.LTGRAY)
        log.gravity = Gravity.START
        page.addView(log)

        page.addView(text("این نسخه اولیه از PIDهای استاندارد OBD-II استفاده می‌کند. قابلیت‌های اختصاصی CNG، ABS، ایربگ و کدگذاری هنوز پیاده‌سازی نشده‌اند.", 12f, Color.YELLOW))

        scroll.addView(page)
        setContentView(scroll)
    }

    private fun requestBtPermission() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), 77
            )
        }
    }

    
    private fun connectToObd() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestBtPermission()
            return
        }

        thread {
            try {
                try { socket?.close() } catch (_: Exception) {}
                socket = null
                input = null
                output = null

                val btAdapter = adapter ?: throw Exception("بلوتوث پشتیبانی نمی‌شود.")
                
val device = btAdapter.bondedDevices.firstOrNull {
    it.address.equals("00:10:CC:4F:36:03", true)
} ?: throw Exception("دستگاه OBDII پیدا نشد.")
                runOnUiThread {
                    status.text = "در حال اتصال..."
                    status.setTextColor(Color.YELLOW)
                }

                btAdapter.cancelDiscovery()
                Thread.sleep(700)

                val errors = mutableListOf<String>()
                var connected: BluetoothSocket? = null

                fun tryConnect(label: String, createSocket: () -> BluetoothSocket) {
                    if (connected != null) return
                    var candidate: BluetoothSocket? = null
                    try {
                        candidate = createSocket()
                        candidate.connect()
                        connected = candidate
                    } catch (e: Exception) {
                        try { candidate?.close() } catch (_: Exception) {}
                        errors.add("$label: ${e.message ?: "ناموفق"}")
                        Thread.sleep(500)
                    }
                }

                tryConnect("RFCOMM امن") {
                    device.createRfcommSocketToServiceRecord(spp)
                }
                tryConnect("RFCOMM غیرامن") {
                    device.createInsecureRfcommSocketToServiceRecord(spp)
                }
                tryConnect("کانال ۱") {
                    val method = device.javaClass.getMethod(
                        "createRfcommSocket",
                        Int::class.javaPrimitiveType!!
                    )
                    method.invoke(device, 1) as BluetoothSocket
                }

                val s = connected ?: throw Exception(
                    "همه روش‌ها ناموفق بودند: " + errors.joinToString(" | ")
                )

                socket = s
                input = s.inputStream
                output = s.outputStream

                listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")
                    .forEach { command(it) }

                runOnUiThread {
                    status.text = "متصل به OBDII"
                    status.setTextColor(Color.GREEN)
                    append("اتصال بلوتوث برقرار شد.")
                }

            } catch (e: Exception) {
                try { socket?.close() } catch (_: Exception) {}
                socket = null
                input = null
                output = null
                runOnUiThread {
                    status.text = "اتصال ناموفق"
                    status.setTextColor(Color.RED)
                    append(e.message ?: "خطای نامشخص")
                }
            }
        }
    }
    private fun command(cmd: String): String {
        val out = output ?: throw Exception("ابتدا متصل شوید")
        val inp = input ?: throw Exception("جریان ورودی آماده نیست")

        out.write((cmd + "\r").toByteArray())
        out.flush()

        val result = StringBuilder()
        val end = System.currentTimeMillis() + 1800

        while (System.currentTimeMillis() < end) {
            if (inp.available() > 0) {
                val b = inp.read()
                if (b >= 0 && b != 62) result.append(b.toChar())
                if (b == 62) break
            } else Thread.sleep(25)
        }

        return result.toString().replace("\r", " ").trim()
    }

    private fun send(cmd: String) {
        thread {
            try {
                val r = command(cmd)
                runOnUiThread { append("$cmd  →  $r") }
            } catch (e: Exception) {
                runOnUiThread { append(e.message ?: "خطا") }
            }
        }
    }

    @Volatile private var polling = false

    private fun startPolling() {
        if (socket == null) {
            append("ابتدا به OBDII متصل شوید.")
            return
        }
        if (polling) return

        polling = true
        thread {
            val pids = listOf("010C", "010D", "0105", "0142", "0111", "010B")

            while (polling) {
                try {
                    val raw = pids.associateWith { command(it) }
                    val rpm = decode(raw["010C"] ?: "", 2) { a, b -> ((a * 256 + b) / 4).toString() }
                    val speed = decode(raw["010D"] ?: "", 1) { a, _ -> a.toString() }
                    val temp = decode(raw["0105"] ?: "", 1) { a, _ -> (a - 40).toString() }
                    val volts = voltage(raw["0142"] ?: "")
                    val throttle = decode(raw["0111"] ?: "", 1) { a, _ -> (a * 100 / 255).toString() }
                    val map = decode(raw["010B"] ?: "", 1) { a, _ -> a.toString() }
val batteryVoltage = adapterVoltage(command("ATRV"))
                    runOnUiThread {
                        values.text = "RPM: $rpm     سرعت: $speed km/h\nدمای آب: $temp °C     ولتاژ: $batteryVoltage V\nدریچه گاز: $throttle %     MAP: $map kPa"
                    }
                } catch (e: Exception) {
                    runOnUiThread { append("خطای خواندن: ${e.message}") }
                }
                Thread.sleep(900)
            }
        }
    }

    private fun decode(s: String, bytes: Int, f: (Int, Int) -> String): String {
        val hex = s.uppercase().replace(Regex("[^0-9A-F]"), "")
        val i = hex.indexOf("41")
        if (i < 0 || hex.length < i + 4 + bytes * 2) return "—"
        val a = hex.substring(i + 4, i + 6).toInt(16)
        val b = if (bytes > 1) hex.substring(i + 6, i + 8).toInt(16) else 0
        return f(a, b)
    }

    private fun voltage(s: String): String {
        val hex = s.uppercase().replace(Regex("[^0-9A-F]"), "")
        val i = hex.indexOf("4142")
        if (i < 0 || hex.length < i + 8) return "—"
        return String.format("%.1f", hex.substring(i + 4, i + 8).toInt(16) / 1000.0)
    }
private fun adapterVoltage(s: String): String {
    val v = Regex("""\d+(\.\d+)?""").find(s)?.value
    return v ?: "—"
}
    private fun append(s: String) {
        log.text = (log.text.toString() + "\n" + s).takeLast(5000)
    }

    override fun onDestroy() {
        polling = false
        try { socket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
