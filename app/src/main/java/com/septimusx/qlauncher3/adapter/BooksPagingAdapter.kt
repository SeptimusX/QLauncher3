package com.septimusx.qlauncher3.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.septimusx.qlauncher3.databinding.ItemBookBinding
import com.septimusx.qlauncher3.model.BookInfo
import java.io.File

class BooksPagingAdapter(
    private val onBookClick: (BookInfo) -> Unit
) : PagingDataAdapter<BookInfo, BooksPagingAdapter.BookViewHolder>(BookDiffCallback()) {

    inner class BookViewHolder(
        private val binding: ItemBookBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(book: BookInfo?) {
            if (book == null) return

            binding.bookTitle.text = book.title
            binding.bookTitle.setTextColor(Color.BLACK)

            binding.bookAuthor.text = book.author
            binding.bookAuthor.setTextColor(Color.BLACK)

            if (book.coverPath != null && File(book.coverPath).exists()) {
                binding.bookCover.load(File(book.coverPath)) {
                    crossfade(false)
                }
            } else {
                // Use placeholder cover image for MOBI/AZW3 files that don't have extractable covers
                binding.bookCover.setImageResource(com.septimusx.qlauncher3.R.drawable.cover_na)
            }

            if (book.progress > 0) {
                binding.progressContainer.visibility = View.VISIBLE
                binding.progressBar.progress = book.progress
                binding.progressText.text = "已读 " + book.progress + "%"
                binding.progressText.setTextColor(Color.BLACK)
            } else {
                binding.progressContainer.visibility = View.GONE
            }

            binding.root.setOnClickListener {
                onBookClick(book)
            }

            binding.root.setBackgroundColor(Color.WHITE)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BookViewHolder {
        val binding = ItemBookBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return BookViewHolder(binding)
    }

    override fun onBindViewHolder(holder: BookViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class BookDiffCallback : DiffUtil.ItemCallback<BookInfo>() {
        override fun areItemsTheSame(oldItem: BookInfo, newItem: BookInfo): Boolean {
            return oldItem.file.absolutePath == newItem.file.absolutePath
        }
        override fun areContentsTheSame(oldItem: BookInfo, newItem: BookInfo): Boolean {
            return oldItem == newItem
        }
    }
}
