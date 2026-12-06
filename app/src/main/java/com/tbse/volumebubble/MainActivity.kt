/*
 * Copyright Txus Ballesteros 2015 (@txusballesteros)
 *
 * This file is part of some open source application.
 *
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
 * Contact: Txus Ballesteros <txus.ballesteros@gmail.com>
 */
package com.tbse.volumebubble

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.firebase.FirebaseApp
import com.tbse.volumebubble.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val preferences by lazy { BubblePreferences.open(this) }
    private var adding = false
    private var askedForNotifications = false
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == BubblePreferences.ENABLED) updateControls()
    }

    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updateControls()
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        addBubble()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        FirebaseApp.initializeApp(this)
        setContentView(binding.root)
        askedForNotifications = savedInstanceState?.getBoolean(ASKED_FOR_NOTIFICATIONS) ?: false

        val content = binding.settingsContent
        val bottom = content.paddingBottom
        val top = content.paddingTop
        val left = content.paddingLeft
        val right = content.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            content.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
            insets
        }

        binding.add.setOnClickListener { requestAdd() }
        binding.remove.setOnClickListener { BubbleService.remove(this) }
        binding.about.setOnClickListener { showAboutDialog() }
        binding.batterySettings.setOnClickListener { openBatterySettings() }
        configureSlider(binding.sizeSlider, BubblePreferences.SIZE, BubblePreferences.sizeRange, BubblePreferences.DEFAULT_SIZE) {
            binding.sizeLabel.text = getString(R.string.bubble_size_value, it)
        }
        configureSlider(binding.opacitySlider, BubblePreferences.OPACITY, BubblePreferences.opacityRange, BubblePreferences.DEFAULT_OPACITY) {
            binding.opacityLabel.text = getString(R.string.bubble_opacity_value, it)
        }
        binding.lockPosition.isChecked = preferences.getBoolean(BubblePreferences.LOCKED, false)
        binding.lockPosition.setOnCheckedChangeListener { _, checked ->
            preferences.edit().putBoolean(BubblePreferences.LOCKED, checked).apply()
        }
        binding.showLevel.isChecked = preferences.getBoolean(BubblePreferences.SHOW_LEVEL, false)
        binding.showLevel.setOnCheckedChangeListener { _, checked ->
            preferences.edit().putBoolean(BubblePreferences.SHOW_LEVEL, checked).apply()
        }
        setupColorPicker()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(ASKED_FOR_NOTIFICATIONS, askedForNotifications)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        updateControls()
    }

    override fun onPause() {
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        super.onPause()
    }

    private fun updateControls() {
        val allowed = BubblePreferences.canDraw(this)
        binding.needPerms.visibility = if (allowed) View.GONE else View.VISIBLE
        binding.add.setText(if (allowed) R.string.add_bubble else R.string.request_permission)
        binding.add.isEnabled = !adding
        binding.remove.isEnabled = preferences.getBoolean(BubblePreferences.ENABLED, false) && !adding
    }

    private fun configureSlider(
        slider: Slider, key: String, range: IntRange, default: Int, updateLabel: (Int) -> Unit
    ) {
        slider.valueFrom = range.first.toFloat()
        slider.valueTo = range.last.toFloat()
        slider.stepSize = 1f
        val initial = preferences.getInt(key, default).coerceIn(range)
        slider.value = initial.toFloat()
        updateLabel(initial)
        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val setting = value.toInt()
                updateLabel(setting)
                preferences.edit().putInt(key, setting).apply()
            }
        }
    }

    private fun setupColorPicker() {
        val colors = ArrayAdapter.createFromResource(this, R.array.bubble_colors, android.R.layout.simple_spinner_item)
        colors.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.colorPicker.adapter = colors
        binding.colorPicker.setSelection(preferences.getInt(BubblePreferences.COLOR, 0).coerceIn(0, colors.count - 1))
        binding.colorPicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                preferences.edit().putInt(BubblePreferences.COLOR, position).apply()
            }
        }
    }

    private fun requestAdd() {
        if (!BubblePreferences.canDraw(this)) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri())
            try {
                overlayPermission.launch(intent)
            } catch (_: ActivityNotFoundException) {
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
            } catch (_: SecurityException) {
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
            }
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedForNotifications &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedForNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            addBubble()
        }
    }

    private fun addBubble() {
        if (adding) return
        adding = true
        updateControls()
        val result = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (isDestroyed || isFinishing) return
                adding = false
                updateControls()
                if (resultCode == BubbleService.ADDED) {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !moveTaskToBack(true)) finish()
                } else {
                    showMessage(R.string.bubble_add_failed)
                }
            }
        }
        if (!BubbleService.start(this, result)) {
            adding = false
            updateControls()
            showMessage(R.string.bubble_add_failed)
        }
    }

    private fun openBatterySettings() {
        if (Build.VERSION.SDK_INT >= 23 && launchSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return
        openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    }

    private fun packageUri() = Uri.fromParts("package", packageName, null)

    private fun openSettings(intent: Intent) {
        if (!launchSettings(intent)) showMessage(R.string.settings_unavailable)
    }

    private fun launchSettings(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun showMessage(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun showAboutDialog() {
        val view = layoutInflater.inflate(R.layout.content_about, null)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.title_activity_about)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        view.findViewById<MaterialButton>(R.id.play_game_button).setOnClickListener {
            startActivity(Intent(this, GameActivity::class.java))
            dialog.dismiss()
        }
        dialog.show()
    }

    companion object {
        private const val ASKED_FOR_NOTIFICATIONS = "asked_for_notifications"
    }
}
