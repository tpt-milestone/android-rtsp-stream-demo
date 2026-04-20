package com.example.rtspapplication

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.rtspapplication.databinding.ActivitySetupBinding

class SetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbar) { view, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            view.setPadding(view.paddingLeft, statusBarHeight, view.paddingRight, view.paddingBottom)
            insets
        }

        // Disable stream count selection when Web is chosen
        binding.radioGroupPlayerType.setOnCheckedChangeListener { _, checkedId ->
            val isNative = checkedId == R.id.radioNative
            val streamGroup = binding.radioGroupStreamCount
            for (i in 0 until streamGroup.childCount) {
                streamGroup.getChildAt(i).isEnabled = isNative
            }
            if (!isNative) {
                binding.radioStream1.isChecked = true
            }
        }

        binding.buttonStart.setOnClickListener {
            val isNative = binding.radioNative.isChecked

            val streamCount = if (!isNative) 1 else when (binding.radioGroupStreamCount.checkedRadioButtonId) {
                R.id.radioStream1 -> 1
                R.id.radioStream2 -> 2
                R.id.radioStream3 -> 3
                R.id.radioStream4 -> 4
                R.id.radioStream5 -> 5
                else -> 1
            }

            val rtspUrl = binding.editTextRtspHost.text?.toString()?.trim().orEmpty()
            if (rtspUrl.isEmpty()) {
                Toast.makeText(this, "Please enter an RTSP URL", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_IS_NATIVE, isNative)
                putExtra(PlayerActivity.EXTRA_STREAM_COUNT, streamCount)
                putExtra(PlayerActivity.EXTRA_RTSP_HOST, rtspUrl)
            }
            startActivity(intent)
        }
    }
}
