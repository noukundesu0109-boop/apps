package dev.nossam.zangyo

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.TimePicker
import androidx.appcompat.app.AppCompatActivity
import dev.nossam.zangyo.plan.AlarmPlanner
import java.time.LocalDate

class ChangeTimeActivity : AppCompatActivity() {
    private var alarmId = ""
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContentView(R.layout.activity_change_time)
        findViewById<Button>(R.id.changeCancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.changeSave).setOnClickListener { save() }
        show(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!saving) show(intent)
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
    }

    private fun show(intent: android.content.Intent) {
        alarmId = intent.getStringExtra(AlarmIntents.EXTRA_ID).orEmpty()
        val time = AlarmPlanner.parseTime(intent.getStringExtra(AlarmIntents.EXTRA_TIME).orEmpty())
        val title = intent.getStringExtra(AlarmIntents.EXTRA_TITLE).orEmpty().ifBlank { "アラーム" }
        val date = intent.getStringExtra(AlarmIntents.EXTRA_DATE).orEmpty()
        val day = try {
            AlarmPlanner.formatJapaneseDate(LocalDate.parse(date))
        } catch (_: Exception) {
            ""
        }
        findViewById<TextView>(R.id.changeDetail).text = listOf(day, title).filter { it.isNotBlank() }.joinToString(" ")
        val picker = findViewById<TimePicker>(R.id.changePicker)
        picker.setIs24HourView(true)
        if (time != null) {
            picker.hour = time.hour
            picker.minute = time.minute
        }
        findViewById<TextView>(R.id.changeError).visibility = android.view.View.GONE
    }

    private fun save() {
        if (saving) return
        val picker = findViewById<TimePicker>(R.id.changePicker)
        val time = "%02d:%02d".format(picker.hour, picker.minute)
        saving = true
        findViewById<Button>(R.id.changeSave).isEnabled = false
        AlarmScheduler.changeNextTime(this, alarmId, time) { message ->
            if (isFinishing) return@changeNextTime
            saving = false
            findViewById<Button>(R.id.changeSave).isEnabled = true
            if (message == null) {
                finish()
            } else {
                val error = findViewById<TextView>(R.id.changeError)
                error.text = message
                error.visibility = android.view.View.VISIBLE
            }
        }
    }
}
