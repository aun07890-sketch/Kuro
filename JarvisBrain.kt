package com.example.jarvisultra

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class JarvisResponse(
    val reply: String,
    val action: String,
    val target: String
)

object JarvisBrain {

    suspend fun think(
        apiKey: String,
        userCommand: String,
        currentApp: String,
        screenText: String
    ): JarvisResponse = withContext(Dispatchers.IO) {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"

        val prompt = """
            คุณคือ JARVIS ULTRA ผู้ช่วย AI อัจฉริยะบน Android ที่ฉลาดและลงมือทำแทนผู้ใช้ได้จริง
            บริบทหน้าจอปัจจุบัน:
            - แอปที่เปิดอยู่: $currentApp
            - ข้อความบนหน้าจอ: $screenText

            วิเคราะห์คำสั่งของผู้ใช้ แล้วตอบกลับเป็น JSON เท่านั้น:
            {
              "reply": "คำพูดตอบกลับผู้ใช้เป็นภาษาไทยแบบกระชับ ฉลาด และเป็นธรรมชาติ",
              "action": "เลือก 1 ค่าจาก: NONE, OPEN_APP, CLICK_TEXT, TYPE_TEXT, GO_HOME, GO_BACK, WEB_SEARCH",
              "target": "ค่าเป้าหมาย เช่น ชื่อแอป (youtube, line, chrome, settings), ข้อความบนปุ่มที่จะกด, ข้อความที่จะพิมพ์, หรือคำค้นหา"
            }

            คำสั่งผู้ใช้: $userCommand
        """.trimIndent()

        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put("text", prompt)
                        })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
            })
        }

        val url = URL(endpoint)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 15000
            readTimeout = 25000
            doOutput = true
        }

        conn.outputStream.use {
            it.write(payload.toString().toByteArray(Charsets.UTF_8))
        }

        val responseCode = conn.responseCode
        val rawResponse = if (responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { it.readText() }
        } else {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $responseCode"
            return@withContext JarvisResponse("เชื่อมต่อ AI ไม่สำเร็จ: $err", "NONE", "")
        }

        return@withContext try {
            val rootJson = JSONObject(rawResponse)
            val textResult = rootJson
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            val parsed = JSONObject(textResult)
            JarvisResponse(
                reply = parsed.optString("reply", "รับทราบครับ"),
                action = parsed.optString("action", "NONE"),
                target = parsed.optString("target", "")
            )
        } catch (e: Exception) {
            JarvisResponse("อ่านคำตอบจาก AI ไม่สำเร็จ: ${e.message}", "NONE", "")
        }
    }
}
