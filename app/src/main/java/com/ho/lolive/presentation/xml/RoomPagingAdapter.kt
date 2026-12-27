package com.ho.lolive.presentation.xml

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import coil.size.Precision
import com.ho.lolive.R
import com.ho.lolive.domain.model.LiveRoom

class RoomPagingAdapter(
    private val onClick: (String) -> Unit,
) : PagingDataAdapter<LiveRoom, RoomPagingAdapter.RoomViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RoomViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_live_room, parent, false)
        return RoomViewHolder(view, onClick)
    }

    override fun onBindViewHolder(holder: RoomViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class RoomViewHolder(
        itemView: View,
        private val onClick: (String) -> Unit,
    ) : RecyclerView.ViewHolder(itemView) {
        private val coverImage: ImageView = itemView.findViewById(R.id.roomCoverImage)
        private val titleText: TextView = itemView.findViewById(R.id.roomTitleText)
        private var bound: LiveRoom? = null

        init {
            itemView.setOnClickListener {
                bound?.id?.let(onClick)
            }
        }

        fun bind(item: LiveRoom?) {
            val previous = bound
            bound = item
            if (item == null) {
                titleText.text = null
                coverImage.dispose()
                coverImage.setImageDrawable(null)
                itemView.isEnabled = false
                return
            }
            if (previous?.title != item.title) titleText.text = item.title
            // 由 Coil 按 ImageView 实测尺寸采样，复用未变化的封面。
            if (previous?.coverUrl != item.coverUrl) {
                coverImage.load(item.coverUrl) {
                    // 允许复用已有的足够大位图，避免横竖屏来回切换时重复解码。
                    precision(Precision.INEXACT)
                    crossfade(false)
                    placeholder(R.color.home_outline)
                    error(R.color.home_outline)
                }
            }
            itemView.isEnabled = true
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<LiveRoom>() {
            override fun areItemsTheSame(oldItem: LiveRoom, newItem: LiveRoom): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: LiveRoom, newItem: LiveRoom): Boolean {
                return oldItem == newItem
            }
        }
    }
}
