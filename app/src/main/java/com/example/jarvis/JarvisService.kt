package com.example.jarvis

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import android.widget.Toast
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
    @Volatile private var speaking = false
    private val window = 60000L
    private val ui = Handler(Looper.getMainLooper())
    private val wakeWords = listOf("jarvis", "jar vis", "travis", "jarvas", "javis", "jarves", "jarvice", "gar vis")

    // Your music app name, for example "VLC". Leave empty to use the default music app.
    private val musicApp = ""

    private val units = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
        "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15,
        "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19
    )
    private val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50)

    private class Tm(val h: Int, val m: Int, val explicit: Boolean)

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

        Pending.say = { t -> say(t) }

        tts = TextToSpeech(this) {
            tts.language = Locale.US
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { resumeSoon() }
                override fun onError(id: String?) { resumeSoon() }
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
        if (speaking) return
        val said = JSONObject(h ?: return).optString("text")
        if (said.isBlank()) return
        val now = System.currentTimeMillis()
        val wake = wakeWords.firstOrNull { it in said }
        if (wake != null) {
            awakeUntil = now + window
            val cmd = said.substringAfter(wake).trim()
            if (cmd.isBlank()) say("Yes") else handle(cmd)
        } else if (now < awakeUntil) {
            handle(said)
        }
    }

    // Stop the microphone while Jarvis talks, so it never hears its own voice.
    private fun say(t: String) {
        speaking = true
        speech?.setPause(true)
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "j")
        ui.postDelayed({ if (!tts.isSpeaking) resumeListening() }, 10000)
    }

    private fun resumeSoon() {
        ui.postDelayed({ if (!tts.isSpeaking) resumeListening() }, 800)
    }

    private fun resumeListening() {
        speaking = false
        speech?.reset()
        speech?.setPause(false)
    }

    private fun toast(t: String) {
        ui.post { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }
    }

    private fun go(i: Intent) { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    private fun norm(x: String) = x.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
        }
        return d[a.length][b.length]
    }

    private fun handle(s: String) {
        awakeUntil = System.currentTimeMillis() + window
        toast("Heard: $s")
        val w = s.split(" ").filter { it.isNotBlank() }.dropWhile { it == "yes" || it == "yeah" || it == "yep" }
        if (w.isEmpty()) return
        val callW = setOf("call", "cool", "all", "fall", "tall", "hall", "cole", "caw", "calls")
        val sendW = setOf("send", "sent", "sand", "text", "message")
        val openW = setOf("open", "opened", "opening")
        val cancelW = setOf("cancel", "off", "of", "delete", "stop", "remove", "dismiss", "disable")
        val isAlarm = "alarm" in w || "alarms" in w || ("wake" in w && "me" in w)
        val head = w[0]
        when {
            head in setOf("sleep", "bye", "goodbye") -> { awakeUntil = 0; say("Okay") }
            isAlarm && w.any { it in cancelW } -> cancelAlarm(w)
            isAlarm -> setAlarm(w)
            "play" in w && ("music" in w || "song" in w || "songs" in w) -> playMusic()
            ("stop" in w || "pause" in w) && "music" in w -> { say("Pausing"); mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE) }
            "next" in w && ("song" in w || "music" in w) -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous" in w && ("song" in w || "music" in w) -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "data" in w && ("off" in w || "of" in w) -> setData(false)
            "data" in w && "on" in w -> setData(true)
            head in openW && w.size > 1 -> {
                val rest = w.drop(1).joinToString(" ")
                if ("gallery" in rest || "photo" in rest) openGallery() else openApp(rest)
            }
            head in callW && w.size > 1 -> callContact(w.drop(1).joinToString(" "))
            head in sendW && w.size > 2 -> sendWhatsapp(w.drop(1))
            "time" in w -> say("It is " + SimpleDateFormat("h mm a", Locale.US).format(Date()))
            "gallery" in w || "photos" in w -> openGallery()
            else -> say("I heard $s. I do not know that command")
        }
    }

    // ---------- alarms ----------

    private fun nums(w: List<String>): List<Int> {
        val out = ArrayList<Int>()
        var k = 0
        while (k < w.size) {
            val x = w[k]
            val t = tens[x]
            val u = units[x] ?: x.toIntOrNull()
            if (t != null) {
                val nx = if (k + 1 < w.size) units[w[k + 1]] else null
                if (nx != null && nx in 1..9) { out.add(t + nx); k++ } else out.add(t)
            } else if (x == "oh" || x == "o") {
                out.add(-1)
            } else if (u != null) {
                out.add(u)
            }
            k++
        }
        return out
    }

    private fun parseTime(w: List<String>): Tm? {
        var pm = false
        var am = false
        for (k in w.indices) {
            val x = w[k]
            val nx = if (k + 1 < w.size) w[k + 1] else ""
            if (x == "pm" || x == "evening" || x == "night" || x == "afternoon") pm = true
            if (x == "am" || x == "morning") am = true
            if (x == "p" && nx == "m") pm = true
            if (x == "a" && nx == "m") am = true
        }
        var vals = nums(w)
        // the word "for" is sometimes heard as "four"
        val ai = w.indexOfFirst { it == "alarm" || it == "alarms" }
        if (ai >= 0 && ai + 1 < w.size && w[ai + 1] == "four" && vals.size >= 2 &&
            (vals.size >= 3 || vals[1] in 1..12)) {
            vals = vals.drop(1)
        }
        if (vals.isEmpty()) return null
        val h = vals[0]
        if (h < 0 || h > 23) return null
        var m = 0
        if ("half" in w && "past" in w) m = 30
        else if ("quarter" in w && "past" in w) m = 15
        else if (vals.size >= 2) {
            m = if (vals[1] == -1) (if (vals.size >= 3 && vals[2] in 0..9) vals[2] else 0) else vals[1]
        }
        if (m < 0 || m > 59) return null
        var hh = h
        var explicit = false
        if (pm || am) {
            explicit = true
            if (pm && hh < 12) hh += 12
            if (am && hh == 12) hh = 0
        } else if (hh in 1..12) {
            val now = Calendar.getInstance()
            val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val a = (hh % 12) * 60 + m
            val b = a + 720
            val da = (a - nowMin + 1440) % 1440
            val db = (b - nowMin + 1440) % 1440
            hh = if (da <= db) a / 60 else b / 60
        }
        return Tm(hh, m, explicit)
    }

    private fun fmt(h: Int, m: Int): String {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, h)
        c.set(Calendar.MINUTE, m)
        return SimpleDateFormat("h mm a", Locale.US).format(c.time)
    }

    private fun setAlarm(w: List<String>) {
        val t = parseTime(w)
        if (t == null) { say("Tell me the time. For example, set alarm for six thirty a m"); return }
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, t.h)
            .putExtra(AlarmClock.EXTRA_MINUTES, t.m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        try {
            go(i)
            say("Alarm set for " + fmt(t.h, t.m))
        } catch (e: Exception) {
            say("I could not set the alarm")
        }
    }

    private fun cancelAlarm(w: List<String>) {
        val t = parseTime(w)
        val i = Intent(AlarmClock.ACTION_DISMISS_ALARM)
        var what = "the next alarm"
        if ("all" in w || "every" in w) {
            i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_ALL)
            what = "all alarms"
        } else if (t != null && t.explicit) {
            i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
            i.putExtra(AlarmClock.EXTRA_HOUR, t.h)
            i.putExtra(AlarmClock.EXTRA_MINUTES, t.m)
            what = "the alarm for " + fmt(t.h, t.m)
        } else {
            i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT)
        }
        try {
            go(i)
            say("Cancelling $what")
        } catch (e: Exception) {
            say("Your clock app cannot do that. Opening your alarms")
            try { go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) } catch (e2: Exception) { }
        }
    }

    // ---------- data, music, apps ----------

    private fun setData(on: Boolean) {
        val svc = SendClickService.instance
        if (svc == null) { say("Please turn on Jarvis in accessibility settings"); return }
        svc.setMobileData(on)
    }

    private fun mediaKey(code: Int) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun playMusic() {
        say("Playing music")
        try {
            if (musicApp.isNotBlank()) {
                launchByLabel(musicApp)
            } else {
                go(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
            }
        } catch (e: Exception) { }
        ui.postDelayed({ mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY) }, 2500)
    }

    private fun openGallery() {
        say("Opening gallery")
        go(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
    }

    private fun launchByLabel(name: String): Boolean {
        var key = norm(name)
        if (key == "whatsup") key = "whatsapp"
        if (key.isEmpty()) return false
        val pm = packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = list.firstOrNull { norm(it.loadLabel(pm).toString()).contains(key) }
        val launch = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) } ?: return false
        go(launch)
        return true
    }

    private fun openApp(name: String) {
        if (launchByLabel(name)) say("Opening $name") else say("I cannot find $name")
    }

    // ---------- contacts, calls, WhatsApp ----------

    private fun allContacts(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val cur = contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, null, null, null, null)
        cur?.use {
            while (it.moveToNext()) {
                val n = it.getString(it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)) ?: continue
                val num = it.getString(it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)) ?: continue
                out.add(Pair(n, num))
            }
        }
        return out
    }

    private fun matchContact(spoken: String): Pair<Pair<String, String>, Double>? {
        val key = norm(spoken)
        if (key.isEmpty()) return null
        var best: Pair<String, String>? = null
        var bestScore = 1.0
        for (c in allContacts()) {
            val full = norm(c.first)
            if (full.isEmpty()) continue
            val first = norm(c.first.trim().split(" ")[0])
            if (key.length >= 3 && (full.contains(key) || (first.length >= 3 && key.contains(first)))) {
                if (bestScore > 0.0) { bestScore = 0.0; best = c }
                continue
            }
            for (cand in listOf(full, first)) {
                if (cand.isEmpty()) continue
                val score = dist(key, cand).toDouble() / maxOf(key.length, cand.length)
                if (score < bestScore) { bestScore = score; best = c }
            }
        }
        return if (best != null && bestScore <= 0.45) Pair(best, bestScore) else null
    }

    private fun callContact(spoken: String) {
        val m = matchContact(spoken)
        if (m == null) { say("I cannot find $spoken in contacts"); return }
        val c = m.first
        say("Calling " + c.first)
        go(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + c.second)))
    }

    private fun sendWhatsapp(w: List<String>) {
        var best: Pair<Pair<String, String>, Double>? = null
        var cut = 1
        for (k in 1..minOf(3, w.size - 1)) {
            val m = matchContact(w.take(k).joinToString(" ")) ?: continue
            if (best == null || m.second < best.second) { best = m; cut = k }
        }
        if (best == null) { say("I cannot find that contact"); return }
        val msg = w.drop(cut).joinToString(" ")
        if (msg.isBlank()) { say("What should I send?"); return }
        val c = best.first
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
