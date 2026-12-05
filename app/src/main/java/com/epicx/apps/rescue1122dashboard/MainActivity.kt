package com.epicx.apps.rescue1122dashboard

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.navigation.NavController
import androidx.navigation.findNavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.*
import com.epicx.apps.rescue1122dashboard.databinding.ActivityMainBinding
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import androidx.core.net.toUri
import androidx.preference.PreferenceManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

class MainActivity : AppCompatActivity(), NavigationView.OnNavigationItemSelectedListener {
    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding
    lateinit var navController: NavController
    lateinit var drawerLayout: DrawerLayout

//    Out of Sync Vehicle Monitoring & Alarm System

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        var keepSplashOnScreen = true
        val delay = 2000L
        installSplashScreen().setKeepOnScreenCondition { keepSplashOnScreen }
        Handler(Looper.getMainLooper()).postDelayed({ keepSplashOnScreen = false }, delay)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.appBarMain.toolbar)

        drawerLayout = binding.drawerLayout
        val navView: NavigationView = binding.navView
        val bottomNavigation : BottomNavigationView = findViewById(R.id.bottom_navigation_id)
        val navHost : NavHostFragment = supportFragmentManager.findFragmentById(R.id.fragmentContainer) as NavHostFragment
        navController = navHost.navController

        if (!isNetworkConnected()){
            showErrorDialog()
        }

        appBarConfiguration = AppBarConfiguration(setOf(R.id.MainDashBoard), drawerLayout)
        setupActionBarWithNavController(navController, appBarConfiguration)
        navView.setupWithNavController(navController)
        navView.setNavigationItemSelectedListener(this)
        NavigationUI.setupWithNavController(bottomNavigation, navController)

        navController.addOnDestinationChangedListener { _, destination, _ ->
            when (destination.id) {
                R.id.showEmergencyReports -> {
                    bottomNavigation.visibility = View.GONE
                    // Previously hidden; we now show the toolbar so the Desktop toggle is available.
                    supportActionBar?.show()
                }
                R.id.vehicles3, R.id.selectEmployees, R.id.selectVehiclesType -> {
                    supportActionBar?.hide()
                }
                else -> {
                    bottomNavigation.visibility = View.VISIBLE
                    supportActionBar?.show()
                }
            }
        }

        createNotificationChannels()
        checkAndRequestPermissions()

        val cookies = PreferenceManager.getDefaultSharedPreferences(this).getString("session_cookies", "") ?: ""
        if (cookies.isNotEmpty()) {
            VehicleSyncWorker.schedulePeriodicSync(this)
        }

        checkUpdateAsync(isManual = false)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.my_menu, menu)
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.check_sync_now -> {
                VehicleSyncWorker.triggerOneTimeSync(this)
                android.widget.Toast.makeText(this, "Checking for Out-of-Sync Vehicles...", android.widget.Toast.LENGTH_SHORT).show()
                return true
            }
            R.id.exclude_vehicles -> {
                showExcludeVehiclesDialog()
                return true
            }
          /*  R.id.view_sync_logs -> {
                showSyncLogsDialog()
                return true
            }*/
            R.id.reset -> {
                resetUserNamePassword()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showSyncLogsDialog() {
        val logs = SyncLogger.getLogs(this)
        val scrollView = android.widget.ScrollView(this)
        val textView = android.widget.TextView(this).apply {
            text = logs
            setPadding(32, 32, 32, 32)
            setTextIsSelectable(true)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        scrollView.addView(textView)

        MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog)
            .setTitle("Background Sync Debug Logs")
            .setView(scrollView)
            .setPositiveButton("Close") { dialog, _ -> dialog.dismiss() }
            .setNeutralButton("Clear") { _, _ ->
                SyncLogger.clearLogs(this)
                android.widget.Toast.makeText(this, "Sync logs cleared.", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("SyncLogs", logs)
                clipboard.setPrimaryClip(clip)
                android.widget.Toast.makeText(this, "Logs copied to clipboard!", android.widget.Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    fun showExcludeVehiclesDialog(onSaved: (() -> Unit)? = null) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val defaultExcluded = setOf("AIR_AMB", "GDV", "BOAT")
        val savedSet = prefs.getStringSet("excluded_vehicle_categories", defaultExcluded) ?: defaultExcluded
        val savedCustom = prefs.getString("custom_excluded_prefixes", "") ?: ""

        val dialogView = layoutInflater.inflate(R.layout.dialog_exclude_vehicles, null)
        val cbAirAmbulance = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_air_ambulance)
        val cbGdv = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_gdv)
        val cbBoats = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_boats)
        val cbBikes = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_bikes)
        val cbFiretrucks = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_firetrucks)
        val cbRescueVehicles = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_rescue_vehicles)
        val cbSpecialized = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_specialized)
        val cbAmbulances = dialogView.findViewById<android.widget.CheckBox>(R.id.cb_ambulances)
        val etCustom = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.et_custom_prefixes)

        cbAirAmbulance.isChecked = savedSet.contains("AIR_AMB")
        cbGdv.isChecked = savedSet.contains("GDV")
        cbBoats.isChecked = savedSet.contains("BOAT")
        cbBikes.isChecked = savedSet.contains("BIKE")
        cbFiretrucks.isChecked = savedSet.contains("FIRE")
        cbRescueVehicles.isChecked = savedSet.contains("RESCUE")
        cbSpecialized.isChecked = savedSet.contains("SPECIALIZED")
        cbAmbulances.isChecked = savedSet.contains("AMBULANCE")
        etCustom.setText(savedCustom)

        val builder = MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog)
            .setTitle("Exclude Vehicle Categories")
            .setView(dialogView)
            .setCancelable(onSaved == null)
            .setPositiveButton("Save") { dialog, _ ->
                val newSet = mutableSetOf<String>()
                if (cbAirAmbulance.isChecked) newSet.add("AIR_AMB")
                if (cbGdv.isChecked) newSet.add("GDV")
                if (cbBoats.isChecked) newSet.add("BOAT")
                if (cbBikes.isChecked) newSet.add("BIKE")
                if (cbFiretrucks.isChecked) newSet.add("FIRE")
                if (cbRescueVehicles.isChecked) newSet.add("RESCUE")
                if (cbSpecialized.isChecked) newSet.add("SPECIALIZED")
                if (cbAmbulances.isChecked) newSet.add("AMBULANCE")

                val customText = etCustom.text?.toString()?.trim() ?: ""

                prefs.edit()
                    .putStringSet("excluded_vehicle_categories", newSet)
                    .putString("custom_excluded_prefixes", customText)
                    .putBoolean("is_exclusion_configured", true)
                    .apply()

                android.widget.Toast.makeText(this, "Exclusion settings saved successfully!", android.widget.Toast.LENGTH_SHORT).show()
                dialog.dismiss()

                onSaved?.invoke()
            }

        if (onSaved == null) {
            builder.setNegativeButton("Cancel") { dialog, _ ->
                dialog.dismiss()
            }
        }

        builder.show()
    }

    override fun onSupportNavigateUp(): Boolean {
        val navController = findNavController(R.id.fragmentContainer)
        return navController.navigateUp(appBarConfiguration) || super.onSupportNavigateUp()
    }
    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        when(item.itemId){
            R.id.share->{
                share()
            }
            R.id.rateus->{
                rateUs()
            }
            R.id.privacyPolicy->{
//                privacyPolicy()
            }
            R.id.checkUpdate->{
                checkUpdateAsync(isManual = true)
            }
            R.id.aboutUs->{
                aboutUs()
            }
        }
        drawerLayout.closeDrawer(GravityCompat.START)
        return true
    }

    private fun rateUs() {
        startActivity(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=$packageName")
            )
        )
        startActivity(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("http://play.google.com/store/apps/details?id=$packageName")
            )
        )
    }

    private fun getAppVersionName(): String? {
        return try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            packageInfo.versionName
        } catch (e: PackageManager.NameNotFoundException) {
            e.printStackTrace()
            null
        }
    }

    private fun checkUpdateAsync(isManual: Boolean = false) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val document = Jsoup.connect("https://sites.google.com/view/rescue-dashboard/home")
                    .userAgent("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Mobile Safari/537.36")
                    .timeout(10000)
                    .get()
                if (isFinishing || isDestroyed) return@launch

                val elements = document.getElementsByClass("C9DxTc")
                if (elements.size >= 5) {
                    val appVersion = elements[2].text().trim()
                    val isUpdateAvailableStr = elements[4].text().trim()
                    val updateMessage = if (elements.size > 6 && elements[6].text().isNotBlank()) {
                        elements[6].text().trim()
                    } else {
                        "New update is available. Please update to the latest version."
                    }
                    val currentVersion = getAppVersionName()

                    val isAvailable = isUpdateAvailableStr.equals("yes", ignoreCase = true)

                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            if (isAvailable && currentVersion != appVersion) {
                                goToUpdate(updateMessage)
                            } else if (isManual) {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.app_up_to_date),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                } else if (isManual) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            getString(R.string.update_check_failed),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                if (isManual) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            getString(R.string.update_check_failed),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun goToUpdate(updateMessage: String) {
        MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog)
            .setIcon(R.drawable.update)
            .setTitle(resources.getString(R.string.Update))
            .setMessage(updateMessage)
            .setCancelable(false)
            .setPositiveButton(resources.getString(R.string.updateNow)) { dialog, _ ->
                dialog.dismiss()
                try {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            "market://details?id=$packageName".toUri()
                        )
                    )
                } catch (e: Exception) {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            "http://play.google.com/store/apps/details?id=$packageName".toUri()
                        )
                    )
                }
            }.show()
    }

    private fun isNetworkConnected(): Boolean {
        val cm = this.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.activeNetworkInfo != null
    }

    private fun showErrorDialog() {

        MaterialAlertDialogBuilder(this,R.style.MaterialAlertDialog).setCancelable(false)
            .setTitle(resources.getString(R.string.internet_error_title))
            .setMessage(resources.getString(R.string.internet_error_message))
            .setPositiveButton(resources.getString(android.R.string.ok)) { dialog, _ ->
                if (isNetworkConnected()){
                    dialog.dismiss()
                }else{
                    dialog.dismiss()
                    showErrorDialog()
                }
            }
            .show()
    }
    private fun resetUserNamePassword() {
        MaterialAlertDialogBuilder(this,R.style.MaterialAlertDialog).setCancelable(false)
            .setTitle(resources.getString(R.string.resetTitle))
            .setNegativeButton(resources.getString(R.string.Cancel)) { dialog, _ ->
                dialog.dismiss()
            }
            .setPositiveButton(resources.getString(android.R.string.ok)) { dialog, _ ->
                val settingPreferences = PreferenceManager.getDefaultSharedPreferences(this)
                val editor = settingPreferences.edit()
                editor.putString("userName", null)
                editor.putString("password", null)
                editor.putString("location", null)
                editor.putBoolean("is_exclusion_configured", false)
                editor.remove("session_cookies")
                editor.apply()
                VehicleSyncWorker.cancelPeriodicSync(this)
                dialog.dismiss()
                showExcludeVehiclesDialog {
                    navController.navigate(R.id.saveUserNamePassword)
                }
            }
            .show()
    }

    private fun share() {
        val shareIntent = Intent(Intent.ACTION_SEND)
        shareIntent.type = "text/plain"
        shareIntent.putExtra(Intent.EXTRA_SUBJECT, "Subject Here")
        shareIntent.putExtra(
            Intent.EXTRA_TEXT,
            "https://play.google.com/store/apps/details?id=$packageName"
        )
        startActivity(Intent.createChooser(shareIntent, "Share Via"))
    }

    private fun aboutUs() {

        MaterialAlertDialogBuilder(this,R.style.MaterialAlertDialog)
            .setIcon(R.drawable.logo)
            .setTitle(resources.getString(R.string.companyName))
            .setMessage(resources.getString(R.string.aboutUS))
            .setPositiveButton(resources.getString(android.R.string.ok)) { dialog, _ ->
                if (isNetworkConnected()){
                    dialog.dismiss()
                }else{
                    dialog.dismiss()
                    showErrorDialog()
                }
            }
            .show()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val timerChannel = NotificationChannel(
                "vehicle_timer_channel_silent",
                "Vehicle Countdown Updates",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Silent channel for live countdown ticks"
                setSound(null, null)
                enableVibration(false)
            }
            notificationManager.createNotificationChannel(timerChannel)

            val alarmChannel = NotificationChannel(
                "vehicle_alarm_channel_sound_v2",
                "Vehicle Maintenance Alarm",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alarm channel when vehicle maintenance timer finishes"
                enableVibration(true)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(alarmChannel)
        }
    }

    private fun checkAndRequestPermissions() {
        // Request Notification permission on Android 13+ (API 33+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        // Check Exact Alarm permission on Android 12+ (API 31+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Exception) {}
            }
        }
    }
}