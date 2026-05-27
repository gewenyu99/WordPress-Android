package org.wordpress.android.util.extensions

import uniffi.wp_api.Product

fun Product?.isOnSale(): Boolean = this?.saleCost?.let { it > 0L } == true
