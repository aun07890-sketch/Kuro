package com.example.jarvisultra

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var etApiKey: EditText
    private lateinit var etCommand: EditText
    private lateinit var tvLog: TextView
    private var tts: TextToSpeech? = null
    private var isFloatingRunning = false

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val spokenText = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spokenText.isNullOrBlank()) {
                etCommand.setText(spokenText)
                executeUserCommand(spokenText)
            }
        }
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceInput()
        else Toast.makeText(this, "ต้องอนุญาตไมโครโฟนเพื่อรับคำสั่งเสียง", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etApiKey = findViewById(R.id.etApiKey)
        etCommand = findViewById(R.id.etCommand)
        tvLog = findViewById(R.id.tvLog)
        tts = TextToSpeech(this, this)

        val prefs = getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
        etApiKey.setText(prefs.getString("api_key", ""))

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            val key = etApiKey.text.toString().trim()
            prefs.edit().putString("api_key", key).apply()
            Toast.makeText(this, "บันทึก API Key แล้วครับ", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnEnableAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnToggleFloating).setOnClickListener {
            toggleFloatingButton()
        }

        findViewById<Button>(R.id.btnSend).setOnClickListener {
            val cmd = etCommand.text.toString().trim()
            if (cmd.isNotEmpty()) executeUserCommand(cmd)
        }

        findViewById<Button>(R.id.btnVoice).setOnClickListener {
            checkMicAndListen()
        }

        if (intent?.getBooleanExtra("AUTO_VOICE", false) == true) {
            checkMicAndListen()
        }
    }

    private fun checkMicAndListen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoiceInput()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun toggleFloatingButton() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "เปิดสิทธิ์แสดงทับแอปอื่น แล้วกดปุ่มนี้อีกครั้งครับ", Toast.LENGTH_LONG).show()
            return
        }

        val serviceIntent = Intent(this, FloatingJarvisService::class.java)
        if (!isFloatingRunning) {
            startService(serviceIntent)
            isFloatingRunning = true
            appendLog("เปิดปุ่มลอย JARVIS บนหน้าจอแล้วครับ")
        } else {
            stopService(serviceIntent)
            isFloatingRunning = false
            appendLog("ปิดปุ่มลอย JARVIS แล้วครับ")
        }
    }

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "พูดคำสั่งกับ JARVIS...")
        }
        speechLauncher.launch(intent)
    }

    private fun executeUserCommand(command: String) {
        val apiKey = etApiKey.text.toString().trim()
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "กรุณาใส่ Gemini API Key ก่อนครับ", Toast.LENGTH_SHORT).show()
            return
        }

        getSharedPreferences("jarvis_prefs", MODE_PRIVATE).edit()
            .putString("api_key", apiKey).apply()

        appendLog("คุณ: $command")

        lifecycleScope.launch {
            val result = JarvisBrain.think(
                apiKey = apiKey,
                userCommand = command,
                currentApp = JarvisAccessibilityService.currentPackage,
                screenText = JarvisAccessibilityService.currentScreenText
            )

            appendLog("JARVIS: ${result.reply} [${result.action}: ${result.target}]")
            speakOut(result.reply)
            performAndroidAction(result.action, result.target)
        }
    }

    private fun performAndroidAction(action: String, target: String) {
        val service = JarvisAccessibilityService.instance
        when (action.uppercase()) {
            "OPEN_APP" -> openAppByName(target)
            "CLICK_TEXT" -> {
                val ok = service?.clickByText(target) ?: false
                if (!ok) appendLog("(ไม่พบปุ่ม '$target' บนหน้าจอ)")
            }
            "TYPE_TEXT" -> {
                val ok = service?.inputTextToFocusedField(target) ?: false
                if (!ok) appendLog("(ไม่พบช่องพิมพ์ที่โฟกัสอยู่)")
            }
            "GO_HOME" -> service?.pressHome()
            "GO_BACK" -> service?.pressBack()
            "WEB_SEARCH" -> {
                val uri = Uri.parse("https://www.google.com/search?q=${Uri.encode(target)}")
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        }
    }

    private fun openAppByName(appName: String) {
        val pm = packageManager
        val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val matched = packages.firstOrNull { appInfo ->
            val label = pm.getApplicationLabel(appInfo).toString()
            label.contains(appName, ignoreCase = true) || appInfo.packageName.contains(appName, ignoreCase = true)
        }

        if (matched != null) {
            val launchIntent = pm.getLaunchIntentForPackage(matched.packageName)
            if (launchIntent != null) {
                startActivity(launchIntent)
                return
            }
        }
        appendLog("(ไม่พบแอปชื่อ '$appName' ในเครื่อง)")
    }

    private fun speakOut(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts")
    }

    private fun appendLog(msg: String) {
        tvLog.text = "$msg

${tvLog.text}"
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("th", "TH")
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
