package com.aaudio.mp4packer

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aaudio.mp4packer.databinding.ItemSelectionBinding

class SelectionAdapter(
    private val onRemove: (PackItem) -> Unit
) : RecyclerView.Adapter<SelectionAdapter.VH>() {

    private val data = mutableListOf<PackItem>()

    class VH(val binding: ItemSelectionBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSelectionBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun getItemCount(): Int = data.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = data[position]
        val ctx = holder.itemView.context

        holder.binding.tvName.text = item.displayName()
        holder.binding.tvPath.text = item.file.absolutePath

        holder.binding.tvBadge.text = ctx.getString(
            if (item.isDirectory) R.string.badge_folder else R.string.badge_file
        )
        holder.binding.tvBadge.setBackgroundResource(
            if (item.isDirectory) R.color.badge_folder_bg else R.color.badge_file_bg
        )

        holder.binding.btnRemove.setOnClickListener { onRemove(item) }
    }

    fun add(item: PackItem) {
        data.add(item)
        notifyItemInserted(data.size - 1)
    }

    fun remove(item: PackItem) {
        val idx = data.indexOf(item)
        if (idx >= 0) {
            data.removeAt(idx)
            notifyItemRemoved(idx)
        }
    }

    fun clear() {
        val n = data.size
        data.clear()
        notifyItemRangeRemoved(0, n)
    }

    fun contains(item: PackItem): Boolean = data.contains(item)

    fun snapshot(): List<PackItem> = data.toList()
}