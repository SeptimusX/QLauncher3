package com.septimusx.qlauncher3.adapter

import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.septimusx.qlauncher3.databinding.ItemAppBinding
import com.septimusx.qlauncher3.model.AppInfo

/**
 * Apps标签页的RecyclerView Adapter
 */
class AppsAdapter(
    private val onAppClick: (Intent) -> Unit
) : RecyclerView.Adapter<AppsAdapter.AppViewHolder>() {

    private var apps: List<AppInfo> = emptyList()

    /**
     * App ViewHolder
     */
    inner class AppViewHolder(
        private val binding: ItemAppBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(app: AppInfo) {
            binding.appName.text = app.label
            binding.appIcon.setImageDrawable(app.icon)

            binding.root.setOnClickListener {
                app.launchIntent?.let { onAppClick(it) }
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
        holder.bind(apps[position])
    }

    override fun getItemCount(): Int = apps.size

    /**
     * 提交新数据
     */
    fun submitList(newApps: List<AppInfo>) {
        val diffCallback = AppListDiffCallback(apps, newApps)
        val diffResult = DiffUtil.calculateDiff(diffCallback)
        apps = newApps
        diffResult.dispatchUpdatesTo(this)
    }

    /**
     * DiffCallback 用于高效计算列表差异
     */
    private class AppListDiffCallback(
        private val oldList: List<AppInfo>,
        private val newList: List<AppInfo>
    ) : DiffUtil.Callback() {

        override fun getOldListSize(): Int = oldList.size

        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition].packageName == newList[newItemPosition].packageName
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition] == newList[newItemPosition]
        }
    }
}
