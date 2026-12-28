package com.anynetftp.app.share

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ShareQueue {
    private val _items = MutableStateFlow<List<ShareItem>>(emptyList())
    val items: StateFlow<List<ShareItem>> = _items.asStateFlow()

    @Synchronized
    fun toggle(item: ShareItem): Boolean {
        val current = _items.value.toMutableList()
        val idx = current.indexOfFirst { it.id == item.id }
        val added = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(item)
            true
        }
        _items.value = current
        return added
    }

    @Synchronized
    fun isSelected(id: String): Boolean = _items.value.any { it.id == id }

    @Synchronized
    fun setSingle(item: ShareItem) {
        _items.value = listOf(item)
    }

    @Synchronized
    fun addAll(newItems: List<ShareItem>) {
        val current = _items.value.toMutableList()
        val existingIds = current.mapTo(mutableSetOf()) { it.id }
        for (item in newItems) {
            if (existingIds.add(item.id)) {
                current.add(item)
            }
        }
        _items.value = current
    }

    @Synchronized
    fun clear() {
        _items.value = emptyList()
    }

    fun totalSizeBytes(): Long = _items.value.sumOf { it.sizeBytes }
}
