package com.bossvoice.assistant

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runs one parsed command and returns the line the assistant speaks back.
 * Anything Android blocks for third-party apps (Wi-Fi/BT/airplane toggles on
 * Android 10+) opens the system panel instead of pretending to switch it.
 */
object DeviceController {

    fun execute(ctx: Context, cmd: VoiceCommand): String = try {
        when (cmd.name) {
            "TORCH_ON" -> torch(ctx, true)
            "TORCH_OFF" -> torch(ctx, false)
            "WIFI_ON", "WIFI_OFF" -> panel(
                ctx, Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi"
            )
            "BT_ON", "BT_OFF" -> panel(
                ctx, Settings.Panel.ACTION_BLUETOOTH, Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth"
            )
            "AIRPLANE_ON", "AIRPLANE_OFF" -> open(ctx, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), "Airplane settings")
            "MUTE" -> {
                val am = audio(ctx)
                am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
                "Muted"
            }
            "VOL_UP" -> {
                val am = audio(ctx)
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Volume ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}"
            }
            "VOL_DOWN" -> {
                val am = audio(ctx)
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Volume ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}"
            }
            "VOL_SET" -> {
                val am = audio(ctx)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val level = (cmd.args["level"]?.toIntOrNull() ?: 5).coerceIn(0, max)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
                "Volume $level"
            }
            "BRIGHT_UP" -> brightness(ctx, +25)
            "BRIGHT_DOWN" -> brightness(ctx, -25)
            "MEDIA_PLAY" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            "MEDIA_PAUSE" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "MEDIA_NEXT" -> media(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
            "MEDIA_PREV" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "YOUTUBE" -> {
                val q = cmd.args["query"].orEmpty().ifEmpty { "music" }
                openUrl(ctx, "https://www.youtube.com/results?search_query=" + Uri.encode(q), "Playing $q on YouTube")
            }
            "CALL" -> call(ctx, cmd.args["target"].orEmpty())
            "SEND_SMS" -> sms(ctx, cmd.args["target"].orEmpty(), cmd.args["text"].orEmpty())
            "WHATSAPP" -> whatsapp(ctx, cmd.args["target"].orEmpty(), cmd.args["text"].orEmpty())
            "SET_ALARM" -> alarm(ctx, cmd)
            "SET_TIMER" -> timer(ctx, cmd)
            "OPEN_CAMERA", "TAKE_PHOTO" -> open(ctx, Intent(MediaStore.ACTION_IMAGE_CAPTURE), "Camera open")
            "RECORD_VIDEO" -> open(ctx, Intent(MediaStore.ACTION_VIDEO_CAPTURE), "Video camera open")
            "SCREENSHOT" -> "Screenshot needs an accessibility service; press power and volume down"
            "LOCK_DEVICE" -> lock(ctx)
            "BATTERY" -> battery(ctx)
            "TIME" -> "It is " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            "DATE" -> "Today is " + SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(Date())
            "READ_NOTIFICATIONS" -> NotifListener.summary()
            "WEATHER" -> openUrl(ctx, "https://www.google.com/search?q=weather+today", "Opening weather")
            "OPEN_SETTINGS" -> open(ctx, Intent(Settings.ACTION_SETTINGS), "Settings open")
            "SEARCH" -> {
                val q = cmd.args["query"].orEmpty()
                val i = Intent(Intent.ACTION_WEB_SEARCH)
                i.putExtra(android.app.SearchManager.QUERY, q)
                open(ctx, i, "Searching $q")
            }
            "NAVIGATE" -> {
                val place = cmd.args["place"].orEmpty()
                openUrl(ctx, "geo:0,0?q=" + Uri.encode(place), "Navigating to $place")
            }
            "OPEN_APP" -> openApp(ctx, cmd.args["app"].orEmpty())
            "HELP" -> "You can say: torch on, wifi on, volume up, call mom, send message, " +
                "play music, set alarm for six thirty, take a photo, battery, time, " +
                "open whatsapp, navigate to, search, stop."
            else -> "I did not understand that"
        }
    } catch (e: Exception) {
        "That failed: " + (e.message ?: e.javaClass.simpleName)
    }

    // ---------------------------------------------------------------- pieces --
    private fun audio(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun torch(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        for (id in cm.cameraIdList) {
            val ch = cm.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                cm.setTorchEnabled(id, on)
                return if (on) "Torch on" else "Torch off"
            }
        }
        return "This phone has no flashlight"
    }

    private fun brightness(ctx: Context, delta: Int): String {
        if (!Settings.System.canWrite(ctx)) {
            return "Allow 'modify system settings' for Boss Voice to change brightness"
        }
        val now = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val next = (now + delta).coerceIn(10, 255)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
        return "Brightness $next"
    }

    private fun media(ctx: Context, code: Int) {
        val am = audio(ctx)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** Android 10+ blocks silent radio toggles, so we open the system panel. */
    private fun panel(ctx: Context, action: String, fallback: String, label: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            open(ctx, Intent(action), "Opening $label panel - Android blocks silent toggles")
        } else {
            open(ctx, Intent(fallback), "Opening $label settings")
        }
    }

    private fun open(ctx: Context, intent: Intent, spoken: String): String {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return spoken
    }

    private fun openUrl(ctx: Context, url: String, spoken: String): String =
        open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), spoken)

    private fun numberFor(ctx: Context, target: String): String? {
        val digits = target.filter { it.isDigit() }
        if (digits.length >= 7 && digits.length == target.replace(" ", "").length) return digits
        val uri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(target)
        )
        ctx.contentResolver.query(
            uri,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    private fun call(ctx: Context, target: String): String {
        val number = numberFor(ctx, target) ?: return "I could not find $target in your contacts"
        val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        return "Calling $target"
    }

    private fun sms(ctx: Context, target: String, text: String): String {
        val number = numberFor(ctx, target) ?: return "I could not find $target in your contacts"
        val body = text.ifEmpty { "Sent from Boss Voice" }
        @Suppress("DEPRECATION")
        val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        }
        sm.sendTextMessage(number, null, body, null, null)
        return "Message sent to $target"
    }

    private fun whatsapp(ctx: Context, target: String, text: String): String {
        val number = numberFor(ctx, target) ?: return "I could not find $target in your contacts"
        val digits = number.filter { it.isDigit() }
        val url = "https://wa.me/$digits?text=" + Uri.encode(text)
        return openUrl(ctx, url, "WhatsApp open for $target")
    }

    private fun alarm(ctx: Context, cmd: VoiceCommand): String {
        var hour = cmd.args["hour"]?.toIntOrNull() ?: 6
        val minute = cmd.args["minute"]?.toIntOrNull() ?: 0
        val ampm = cmd.args["ampm"].orEmpty()
        if (ampm == "pm" && hour < 12) hour += 12
        if (ampm == "am" && hour == 12) hour = 0
        if (hour > 23) hour = 23
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return open(ctx, i, "Alarm set for %02d:%02d".format(hour, minute))
    }

    private fun timer(ctx: Context, cmd: VoiceCommand): String {
        val n = cmd.args["minutes"]?.toIntOrNull() ?: 1
        val seconds = if (cmd.args["unit"] == "sec") n else n * 60
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return open(ctx, i, "Timer for $n ${if (cmd.args["unit"] == "sec") "seconds" else "minutes"}")
    }

    private fun lock(ctx: Context): String {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(ctx, AdminReceiver::class.java)
        if (dpm.isAdminActive(admin)) {
            dpm.lockNow()
            return "Locked"
        }
        return "Enable device admin for Boss Voice first"
    }

    private fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery is $pct percent"
    }

    private fun openApp(ctx: Context, name: String): String {
        if (name.isBlank()) return "Which app?"
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
        val wanted = name.lowercase()
        val hit = apps.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            label == wanted || label.contains(wanted) || wanted.contains(label)
        } ?: apps.firstOrNull {
            it.activityInfo.packageName.lowercase().contains(wanted.replace(" ", ""))
        }
        if (hit == null) return "I could not find an app called $name"
        val launch = pm.getLaunchIntentForPackage(hit.activityInfo.packageName)
            ?: return "$name has no launcher screen"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)
        return "Opening ${hit.loadLabel(pm)}"
    }
}
