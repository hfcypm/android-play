package com.playhm.android.core.ui.ext

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.designsystem.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Maps any [Throwable] / [WanError] to localized user-friendly string
 * (1:1 parity with `next-play-hm/src/lib/wan/error-message.ts`).
 */
fun Throwable?.toFriendlyMessage(context: Context): String {
    val wanError = this as? WanError
        ?: return context.getString(R.string.error_network_generic)

    return when (wanError.kind) {
        WanErrorKind.BUSINESS -> wanError.message.ifBlank {
            context.getString(R.string.error_network_generic)
        }
        WanErrorKind.NETWORK -> context.getString(R.string.error_kind_network)
        WanErrorKind.TIMEOUT -> context.getString(R.string.error_kind_timeout)
        WanErrorKind.SERVER -> context.getString(R.string.error_kind_server)
        WanErrorKind.CLIENT -> context.getString(R.string.error_kind_client)
        WanErrorKind.PARSE -> context.getString(R.string.error_kind_parse)
    }
}

fun LifecycleOwner.launchOnStarted(block: suspend CoroutineScope.() -> Unit) {
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED, block)
    }
}

fun Fragment.showToast(message: CharSequence) {
    val ctx = context ?: return
    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
}

fun Context.openExternalBrowser(rawUrl: String): Boolean {
    val valid = UrlPolicy.parseExternalUrl(rawUrl) ?: return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(valid.toASCIIString())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
        true
    }.getOrDefault(false)
}

/**
 * Attaches an infinite-scroll sentinel listener to a [RecyclerView]
 * (1:1 parity with `useScrollEnd` in `next-play-hm`: triggers when within [prefetchThreshold] items
 * of the end, guarded by caller's `hasNextPage && !isFetchingNextPage`).
 */
fun RecyclerView.attachInfiniteScrollListener(
    prefetchThreshold: Int = 4,
    onReachEnd: () -> Unit,
) {
    addOnScrollListener(
        object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 && dx <= 0) return
                val lastVisible = when (val lm = recyclerView.layoutManager) {
                    is GridLayoutManager -> lm.findLastVisibleItemPosition()
                    is LinearLayoutManager -> lm.findLastVisibleItemPosition()
                    else -> return
                }
                val totalCount = recyclerView.layoutManager?.itemCount ?: 0
                if (totalCount == 0) return
                if (lastVisible != RecyclerView.NO_POSITION &&
                    lastVisible >= totalCount - 1 - prefetchThreshold
                ) {
                    onReachEnd()
                }
            }
        },
    )
}

inline fun View.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

inline fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

inline fun <T : ViewBinding> View.inflater(): LayoutInflater = LayoutInflater.from(context)
