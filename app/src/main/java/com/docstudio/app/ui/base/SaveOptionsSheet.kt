package com.docstudio.app.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.setFragmentResult
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.SaveLocation
import com.docstudio.app.databinding.SheetSaveOptionsBinding
import com.docstudio.app.storage.FileSaver
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.util.Locale

/** Point 9: saving options — file name, destination (device folder / custom location), share. */
class SaveOptionsSheet : BottomSheetDialogFragment() {

    private var _binding: SheetSaveOptionsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetSaveOptionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val args = requireArguments()
        val count = args.getInt(ARG_COUNT, 1)
        val mime = args.getString(ARG_MIME).orEmpty()
        val ext = args.getString(ARG_EXT).orEmpty()
        val label = ext.uppercase(Locale.US)

        binding.tvSaveSummary.text = if (count == 1) {
            getString(R.string.save_summary_single, label)
        } else {
            getString(R.string.save_summary_multi, count, label)
        }
        binding.tilName.suffixText = if (count == 1) ".$ext" else "_1.$ext"
        if (savedInstanceState == null) {
            binding.etName.setText(args.getString(ARG_NAME))
            binding.etName.setSelection(binding.etName.text?.length ?: 0)
            if (AppPrefs.saveLocation == SaveLocation.DEVICE) binding.rbDevice.isChecked = true
            else binding.rbCustom.isChecked = true
            binding.cbShare.isChecked = AppPrefs.shareAfterSave
        }
        binding.rbDevice.text = getString(R.string.save_dest_device, FileSaver.deviceLocationLabel(mime))
        binding.rbCustom.setText(if (count == 1) R.string.save_dest_custom_file else R.string.save_dest_custom_folder)
        binding.etName.doAfterTextChanged { binding.tilName.error = null }

        binding.btnSave.setOnClickListener {
            val name = binding.etName.text?.toString()?.trim().orEmpty()
            if (name.isBlank()) {
                binding.tilName.error = getString(R.string.error_name_required)
                return@setOnClickListener
            }
            setFragmentResult(
                REQUEST_KEY,
                Bundle().apply {
                    putString(KEY_NAME, name)
                    putString(KEY_DEST, if (binding.rbDevice.isChecked) DEST_DEVICE else DEST_CUSTOM)
                    putBoolean(KEY_SHARE, binding.cbShare.isChecked)
                }
            )
            dismiss()
        }
    }

    override fun onStart() {
        super.onStart()
        // Open fully: on landscape/short screens the collapsed peek hid the Save button.
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "save_options"
        const val REQUEST_KEY = "save_options_request"
        const val KEY_NAME = "name"
        const val KEY_DEST = "dest"
        const val KEY_SHARE = "share"
        const val DEST_DEVICE = "device"
        const val DEST_CUSTOM = "custom"

        private const val ARG_NAME = "arg_name"
        private const val ARG_COUNT = "arg_count"
        private const val ARG_MIME = "arg_mime"
        private const val ARG_EXT = "arg_ext"

        fun newInstance(name: String, count: Int, mime: String, ext: String) = SaveOptionsSheet().apply {
            arguments = Bundle().apply {
                putString(ARG_NAME, name)
                putInt(ARG_COUNT, count)
                putString(ARG_MIME, mime)
                putString(ARG_EXT, ext)
            }
        }
    }
}
