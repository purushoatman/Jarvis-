package com.example.jarvis

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.ContactsContract
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.text.SimpleDateFormat
import java.util.*

class JarvisService : Service(), RecognitionListener {
    private var speech: SpeechService? = null
    private lateinit var tts: TextToSpeech
    private var awakeUntil = 0L
    private var mutedUntil = 0L
    private val wakeWords = listOf("jarvis", "jar vis", "travis", "jarvas")

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ch = "jarvis"
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(ch, "Jarvis", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch)
            .setContentTitle("Jarvis is listening")
            .setContentText("Say Jarvis")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)

        tts = TextToSpeech(this) {
            tts.language = Locale.US
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { mutedUntil = System.currentTimeMillis() + 1200 }
                override fun onError(id: String?) { mutedUntil = 0 }
            })
        }
        StorageService.unpack(this, "model-en-us", "model",
            { model: Model ->
                speech = SpeechService(Recognizer(model, 16000.0f), 16000.0f)
                speech!!.startListening(this)
            },
            { })
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onResult(h: String?) {
        val said = JSONObject(h ?: return).optString("text")
        if (said.isBlank()) return
        if (tts.isSpeaking || System.currentTimeMillis() < mutedUntil) return
        val wake = wakeWords.firstOrNull { it in said }
        if (wake != null) {
            val cmd = said.substringAfter(wake).trim()
            if (cmd.isBlank()) { awakeUntil = System.currentTimeMillis() + 12000; say("Yes") }
            else handle(cmd)
        } else if (System.currentTimeMillis() < awakeUntil) {
            awakeUntil = 0
            handle(said)
        }
    }

    private fun say(t: String) {
        mutedUntil = System.currentTimeMillis() + 4000
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "j")
    }

    private fun go(i: Intent) { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    private fun norm(x: String) = x.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun handle(s: String) {
        when {
            "time" in s -> say("It is " + SimpleDateFormat("h mm a", Locale.US).format(Date()))
            "gallery" in s || "photos" in s -> {
                say("Opening gallery")
                go(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
            }
            "call " in s -> callContact(s.substringAfter("call ").trim())
            "send " in s -> sendWhatsapp(s.substringAfter("send ").trim())
            "open " in s -> openApp(s.substringAfter("open ").trim())
            else -> say("I heard $s. I do not know that command")
        }
    }

    private fun openApp(name: String) {
        var key = norm(name)
        if (key == "whatsup") key = "whatsapp"
        if (key.isEmpty()) { say("Which app?"); return }
        val pm = packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = list.firstOrNull { norm(it.loadLabel(pm).toString()).contains(key) }
        val launch = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (launch != null) { say("Opening $name"); go(launch) } else say("I cannot find $name")
    }

    private fun findContact(name: String): Pair<String, String>? {
        val cur = contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, null, null, null, null)
        cur?.use {
            while (it.moveToNext()) {
                val n = it.getString(it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME))
                val num = it.getString(it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER))
                if (n.lowercase().contains(name)) return Pair(n, num)
            }
        }
        return null
    }

    private fun callContact(name: String) {
        val c = findContact(name)
        if (c == null) { say("I cannot find $name in contacts"); return }
        say("Calling " + c.first)
        go(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + c.second)))
    }

    private fun sendWhatsapp(rest: String) {
        val name = rest.substringBefore(" ")
        val msg = rest.substringAfter(" ", "")
        if (msg.isBlank()) { say("What should I send?"); return }
        val c = findContact(name)
        if (c == null) { say("I cannot find $name in contacts"); return }
        var num = c.second.filter { it.isDigit() }
        if (num.length == 10) num = "91" + num
        say("Sending to " + c.first)
        Pending.armed = true
        go(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + num + "?text=" + Uri.encode(msg))).setPackage("com.whatsapp"))
    }

    override fun onPartialResult(h: String?) {}
    override fun onFinalResult(h: String?) {}
    override fun onError(e: Exception?) {}
    override fun onTimeout() {}
    override fun onDestroy() { super.onDestroy(); speech?.shutdown(); tts.shutdown() }
}
