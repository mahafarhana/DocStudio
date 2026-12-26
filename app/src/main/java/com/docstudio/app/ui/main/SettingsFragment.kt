package com.docstudio.app.ui.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.docstudio.app.BuildConfig
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.ImageFormat
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.data.SaveLocation
import com.docstudio.app.databinding.FragmentSettingsBinding
import com.docstudio.app.engine.PageSize
import com.docstudio.app.permission.PermissionHelper
import com.docstudio.app.storage.FileUtils
import com.docstudio.app.ui.permission.PermissionActivity
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = FragmentSettingsBinding.bind(view)
        bindAppearance()
        bindSaving()
        bindQuality()
        bindStorage()
        binding.switchOcr.isChecked = AppPrefs.ocrFallback
        binding.switchOcr.setOnCheckedChangeListener { _, checked -> AppPrefs.ocrFallback = checked }
        binding.btnPermissions.setOnClickListener {
            startActivity(Intent(requireContext(), PermissionActivity::class.java))
        }
        binding.btnPrivacy.setOnClickListener { showPrivacy() }
        binding.tvVersion.text = getString(R.string.settings_version, BuildConfig.VERSION_NAME)
    }

    private fun showPrivacy() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_privacy)
            .setMessage(R.string.settings_privacy_text)
            .setPositiveButton(R.string.action_ok, null)
            .setNeutralButton(R.string.settings_privacy_online) { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.settings_privacy_url))))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(requireContext(), R.string.settings_privacy_url, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
        refreshCacheSize()
    }

    private fun bindAppearance() {
        binding.toggleTheme.check(
            when (AppPrefs.nightMode) {
                AppCompatDelegate.MODE_NIGHT_NO -> R.id.btnThemeLight
                AppCompatDelegate.MODE_NIGHT_YES -> R.id.btnThemeDark
                else -> R.id.btnThemeSystem
            }
        )
        binding.toggleTheme.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnThemeLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.btnThemeDark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != AppPrefs.nightMode) {
                AppPrefs.nightMode = mode
                AppCompatDelegate.setDefaultNightMode(mode)
            }
        }

        binding.switchDynamic.isVisible = DynamicColors.isDynamicColorAvailable()
        binding.switchDynamic.isChecked = AppPrefs.dynamicColor
        binding.switchDynamic.setOnCheckedChangeListener { _, checked ->
            if (checked != AppPrefs.dynamicColor) {
                AppPrefs.dynamicColor = checked
                requireActivity().recreate()
            }
        }
    }

    private fun bindSaving() {
        if (AppPrefs.saveLocation == SaveLocation.DEVICE) binding.rbSaveDevice.isChecked = true
        else binding.rbSaveAsk.isChecked = true
        binding.rgSaveLocation.setOnCheckedChangeListener { _, id ->
            AppPrefs.saveLocation = if (id == R.id.rbSaveAsk) SaveLocation.ASK else SaveLocation.DEVICE
        }
        binding.switchShareAfter.isChecked = AppPrefs.shareAfterSave
        binding.switchShareAfter.setOnCheckedChangeListener { _, checked -> AppPrefs.shareAfterSave = checked }
    }

    private fun bindQuality() {
        binding.toggleFormat.check(if (AppPrefs.imageFormat == ImageFormat.PNG) R.id.btnPng else R.id.btnJpg)
        binding.toggleFormat.addOnButtonCheckedListener { _, id, checked ->
            if (checked) {
                AppPrefs.imageFormat = if (id == R.id.btnPng) ImageFormat.PNG else ImageFormat.JPG
                updateQualityVisibility()
            }
        }
        binding.sliderQuality.value = AppPrefs.jpegQuality.toFloat()
        binding.tvQualityLabel.text = getString(R.string.settings_jpeg_quality, AppPrefs.jpegQuality)
        binding.sliderQuality.addOnChangeListener { _, value, _ ->
            AppPrefs.jpegQuality = value.toInt()
            binding.tvQualityLabel.text = getString(R.string.settings_jpeg_quality, value.toInt())
        }
        updateQualityVisibility()

        binding.togglePage.check(if (AppPrefs.pageSize == PageSize.LETTER) R.id.btnLetter else R.id.btnA4)
        binding.togglePage.addOnButtonCheckedListener { _, id, checked ->
            if (checked) AppPrefs.pageSize = if (id == R.id.btnLetter) PageSize.LETTER else PageSize.A4
        }
    }

    private fun updateQualityVisibility() {
        val jpg = AppPrefs.imageFormat == ImageFormat.JPG
        binding.tvQualityLabel.isVisible = jpg
        binding.sliderQuality.isVisible = jpg
    }

    private fun bindStorage() {
        binding.btnClearRecents.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_clear_recents)
                .setMessage(R.string.settings_clear_recents_message)
                .setPositiveButton(R.string.action_clear) { _, _ ->
                    RecentFilesStore.clear()
                    Toast.makeText(requireContext(), R.string.settings_recents_cleared, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
        binding.btnClearCache.setOnClickListener {
            val context = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) { FileUtils.clearWorkDir(context) }
                Toast.makeText(context, R.string.settings_cache_cleared, Toast.LENGTH_SHORT).show()
                refreshCacheSize()
            }
        }
    }

    private fun refreshCacheSize() {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val size = withContext(Dispatchers.IO) { FileUtils.workDirSize(context) }
            _binding?.tvCacheSize?.text = getString(R.string.settings_cache_size, FileUtils.formatSize(size))
        }
    }

    private fun refreshPermissionStatus() {
        // Android 10+ needs no file permissions at all, so there is nothing to show or manage.
        val legacy = PermissionHelper.needsLegacyWrite()
        binding.tvPermStatus.isVisible = legacy
        binding.btnPermissions.isVisible = legacy
        if (legacy) {
            binding.tvPermStatus.setText(
                if (PermissionHelper.allEssentialGranted(requireContext())) R.string.perm_status_granted
                else R.string.perm_status_missing
            )
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
