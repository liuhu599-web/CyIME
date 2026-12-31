package com.kingzcheung.xime.ui.keyboard

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.semantics
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeProviderCompat

/**
 * 打字键测试版：字母键标成安卓「打字键」(isTextEntryKey)，抬手判定由读屏原生打字偏好决定，
 * 应用层不再悬停自判（防重复上屏）。候选/工具栏/全屏不标，保持42版零停稳与解释朗读。
 * 做法借上游 CyIME 1.16.14 ScreenReaderKeys（GPL-3.0）：Compose 无此标注，在无障碍节点外包一层。
 */
internal val TextEntryKeyMarker = SemanticsPropertyKey<Unit>("OfflineImeTextEntryKey")

/** 标在单个字母键语义节点上。 */
internal fun Modifier.textEntryKeyMarker(): Modifier = semantics { this[TextEntryKeyMarker] = Unit }

/** 给键盘 ComposeView 里 Compose 自己建的 View 套标注。 */
internal fun markTextEntryKeys(composeView: ViewGroup) {
    for (index in 0 until composeView.childCount) wrapNodeProvider(composeView.getChildAt(index))
    composeView.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
        override fun onChildViewAdded(parent: View?, child: View?) { child?.let(::wrapNodeProvider) }
        override fun onChildViewRemoved(parent: View?, child: View?) = Unit
    })
}

private fun wrapNodeProvider(view: View) {
    val root = view as? RootForTest ?: return
    val compose = ViewCompat.getAccessibilityDelegate(view) ?: return
    if (compose !is TextEntryKeyDelegate) ViewCompat.setAccessibilityDelegate(view, TextEntryKeyDelegate(compose, root))
}

private class TextEntryKeyDelegate(private val inner: AccessibilityDelegateCompat, private val root: RootForTest) :
    AccessibilityDelegateCompat() {
    private var wrapped: AccessibilityNodeProviderCompat? = null
    private var provider: AccessibilityNodeProviderCompat? = null

    override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProviderCompat? {
        val current = inner.getAccessibilityNodeProvider(host) ?: return null
        if (current !== wrapped) {
            wrapped = current
            provider = TextEntryKeyProvider(current, root,
                host.context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)
        }
        return provider
    }

    override fun sendAccessibilityEvent(host: View, eventType: Int) = inner.sendAccessibilityEvent(host, eventType)
    override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) = inner.sendAccessibilityEventUnchecked(host, event)
    override fun dispatchPopulateAccessibilityEvent(host: View, event: AccessibilityEvent) = inner.dispatchPopulateAccessibilityEvent(host, event)
    override fun onPopulateAccessibilityEvent(host: View, event: AccessibilityEvent) = inner.onPopulateAccessibilityEvent(host, event)
    override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) = inner.onInitializeAccessibilityEvent(host, event)
    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) = inner.onInitializeAccessibilityNodeInfo(host, info)
    override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent) =
        inner.onRequestSendAccessibilityEvent(host, child, event)
    override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?) = inner.performAccessibilityAction(host, action, args)
}

private class TextEntryKeyProvider(private val inner: AccessibilityNodeProviderCompat, private val root: RootForTest,
    private val manager: AccessibilityManager?) :
    AccessibilityNodeProviderCompat() {
    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfoCompat? =
        inner.createAccessibilityNodeInfo(virtualViewId)?.also { info ->
            if (info.isClickable && manager?.isTouchExplorationEnabled == true && virtualViewId in keyIds()) info.isTextEntryKey = true
        }

    private var ids: Set<Int> = emptySet()
    private var idsAt = 0L

    private fun keyIds(): Set<Int> {
        val now = android.os.SystemClock.uptimeMillis()
        if (ids.isEmpty() || now - idsAt > 100) {
            val found = HashSet<Int>()
            fun collect(node: SemanticsNode) { found += node.id; node.children.forEach(::collect) }
            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                .filter { TextEntryKeyMarker in it.config }.forEach(::collect)
            ids = found
            idsAt = now
        }
        return ids
    }

    override fun performAction(virtualViewId: Int, action: Int, arguments: android.os.Bundle?): Boolean =
        inner.performAction(virtualViewId, action, arguments)
    override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): List<AccessibilityNodeInfoCompat>? =
        inner.findAccessibilityNodeInfosByText(text, virtualViewId)
    override fun findFocus(focus: Int): AccessibilityNodeInfoCompat? = inner.findFocus(focus)
    override fun addExtraDataToAccessibilityNodeInfo(virtualViewId: Int, info: AccessibilityNodeInfoCompat, extraDataKey: String,
        arguments: android.os.Bundle?) = inner.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)
}
