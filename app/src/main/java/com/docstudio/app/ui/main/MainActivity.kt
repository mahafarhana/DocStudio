package com.docstudio.app.ui.main

import android.content.Intent
import android.os.Bundle
import androidx.annotation.IdRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.databinding.ActivityMainBinding
import com.docstudio.app.permission.PermissionHelper
import com.docstudio.app.ui.common.applySystemBarInsets
import com.docstudio.app.ui.permission.PermissionActivity
import com.google.android.material.color.DynamicColors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        if (AppPrefs.dynamicColor) DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // BottomNavigationView pads itself for the navigation bar.
        applySystemBarInsets(binding.root, binding.appBar, padBottom = false)
        setSupportActionBar(binding.toolbar)

        binding.bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }
        binding.bottomNav.setOnItemReselectedListener { }

        if (savedInstanceState == null) {
            showTab(R.id.nav_home)
            if (!AppPrefs.onboardingDone && PermissionHelper.needsLegacyWrite()) {
                startActivity(Intent(this, PermissionActivity::class.java))
            }
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        updateTitle(binding.bottomNav.selectedItemId)
    }

    fun selectTab(@IdRes id: Int) {
        binding.bottomNav.selectedItemId = id
    }

    private fun showTab(@IdRes id: Int) {
        updateTitle(id)
        val tag = "tab_$id"
        val manager = supportFragmentManager
        val current = manager.primaryNavigationFragment
        if (current?.tag == tag) return
        val existing = manager.findFragmentByTag(tag)
        manager.commit {
            setReorderingAllowed(true)
            current?.let { hide(it) }
            val target = existing ?: createFragment(id).also { add(R.id.fragmentContainer, it, tag) }
            if (existing != null) show(existing)
            setPrimaryNavigationFragment(target)
        }
    }

    private fun updateTitle(@IdRes id: Int) {
        if (id == R.id.nav_home) binding.toolbar.setLogo(R.drawable.ic_logo) else binding.toolbar.logo = null
        supportActionBar?.title = getString(
            when (id) {
                R.id.nav_files -> R.string.files_title
                R.id.nav_settings -> R.string.nav_settings
                else -> R.string.app_name
            }
        )
    }

    private fun createFragment(@IdRes id: Int): Fragment = when (id) {
        R.id.nav_files -> FilesFragment()
        R.id.nav_settings -> SettingsFragment()
        else -> HomeFragment()
    }
}
