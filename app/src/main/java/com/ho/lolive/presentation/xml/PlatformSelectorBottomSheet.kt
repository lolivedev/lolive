package com.ho.lolive.presentation.xml

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.textfield.TextInputEditText
import com.ho.lolive.R
import com.ho.lolive.domain.model.LivePlatform

object PlatformSelectorBottomSheet {
    fun show(
        context: Context,
        allPlatforms: List<LivePlatform>,
        selectedAddress: String?,
        onSelected: (String) -> Unit,
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val contentView = LayoutInflater.from(context)
            .inflate(R.layout.dialog_platform_selector, null, false)
        dialog.setContentView(contentView)

        val searchEdit = contentView.findViewById<TextInputEditText>(R.id.platformSearchEdit)
        val countText = contentView.findViewById<TextView>(R.id.platformCountText)
        val emptyText = contentView.findViewById<TextView>(R.id.platformEmptyText)
        val recyclerView = contentView.findViewById<RecyclerView>(R.id.platformRecycler)

        val history = PlatformHistory(context)
        val byAddress = allPlatforms.associateBy { it.address }
        val recent = history.addresses().mapNotNull(byAddress::get)
        val choose: (LivePlatform) -> Unit = { platform ->
            history.select(platform.address)
            onSelected(platform.address)
            dialog.dismiss()
        }
        val adapter = PlatformListAdapter(choose)
        val recentAdapter = PlatformListAdapter(choose)
        val sections = ConcatAdapter()
        val recentLabel = SectionTitle(R.string.recent)
        val allLabel = SectionTitle(R.string.all_platforms)
        sections.addAdapter(adapter)
        val grid = GridLayoutManager(context, 2)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                if (sections.adapters.size == 1) return 1
                return if (position == 0 || position == recentAdapter.itemCount + 1) 2 else 1
            }
        }
        recyclerView.layoutManager = grid
        recyclerView.itemAnimator = null
        recyclerView.adapter = sections

        fun render(query: String) {
            val filtered = allPlatforms.filter { platform ->
                if (query.isBlank()) {
                    true
                } else {
                    platform.title.contains(query, ignoreCase = true)
                }
            }
            countText.text = context.getString(
                R.string.platform_sheet_count,
                filtered.size,
                allPlatforms.size,
            )
            emptyText.isVisible = filtered.isEmpty()
            recyclerView.isVisible = filtered.isNotEmpty()
            val showRecents = query.isBlank() && recent.isNotEmpty()
            if (showRecents && sections.adapters.size == 1) {
                recentAdapter.submitPlatforms(recent, selectedAddress)
                sections.addAdapter(0, recentLabel)
                sections.addAdapter(1, recentAdapter)
                sections.addAdapter(2, allLabel)
            } else if (!showRecents && sections.adapters.size > 1) {
                sections.removeAdapter(recentLabel)
                sections.removeAdapter(recentAdapter)
                sections.removeAdapter(allLabel)
            }
            adapter.submitPlatforms(filtered, selectedAddress) {
                grid.scrollToPositionWithOffset(0, 0)
            }
        }

        searchEdit.doAfterTextChanged { editable ->
            render(editable?.toString().orEmpty().trim())
        }
        render("")
        dialog.behavior.maxHeight = (context.resources.displayMetrics.heightPixels * 0.85f).toInt()
        dialog.setDismissWithAnimation(true)
        dialog.behavior.skipCollapsed = true
        dialog.show()
        dialog.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)?.apply {
            background = MaterialShapeDrawable(
                ShapeAppearanceModel.builder(context, R.style.SheetShape, 0).build(),
            ).apply {
                fillColor = android.content.res.ColorStateList.valueOf(context.getColor(R.color.home_card))
            }
        }
        dialog.window?.let { window ->
            InteractionRefreshRate(window).apply {
                track(recyclerView)
                boost()
            }
        }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        return dialog
    }

    private class SectionTitle(private val label: Int) : RecyclerView.Adapter<SectionTitle.Holder>() {
        class Holder(val title: TextView) : RecyclerView.ViewHolder(title)

        override fun getItemCount() = 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val unit = parent.resources.displayMetrics.density
            return Holder(TextView(parent.context).apply {
                setTextAppearance(R.style.SectionLabel)
                setPadding((10 * unit).toInt(), (14 * unit).toInt(), 0, (6 * unit).toInt())
            })
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.title.setText(label)
        }
    }
}
