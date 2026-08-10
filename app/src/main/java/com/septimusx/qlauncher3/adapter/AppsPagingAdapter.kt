package com.septimusx.qlauncher3.adapter

import android.content.Intent
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.septimusx.qlauncher3.databinding.ItemAppBinding
import com.septimusx.qlauncher3.model.AppInfo

class AppsPagingAdapter(
    private val onAppClick: (Intent) -> Unit
) : PagingDataAdapter<AppInfo, AppsPagingAdapter.AppViewHolder>(AppDiffCallback()) {

    inner class AppViewHolder(
        private val binding: ItemAppBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(app: AppInfo?) {
            if (app != null) {
                binding.appName.text = app.label
                binding.appName.setTextColor(Color.BLACK)
                binding.appIcon.setImageDrawable(app.icon)
                val intent = app.launchIntent
                binding.root.setOnClickListener {
                    if (intent != null) {
                        onAppClick(intent)
                    }
                }
                binding.root.setBackgroundColor(Color.WHITE)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val binding = ItemAppBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return AppViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class AppDiffCallback : DiffUtil.ItemCallback<AppInfo>() {
        override fun areItemsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem.packageName == newItem.packageName
        }
        override fun areContentsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem == newItem
        }
    }
}
