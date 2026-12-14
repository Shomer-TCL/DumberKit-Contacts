package com.shomer.contacts.dpad

/** A posted focus transfer belongs to one navigation and can run only once. */
internal class TabFocusRequest {
    class Request(val destination: Int)

    private var pending: Request? = null

    fun begin(destination: Int): Request = Request(destination).also { pending = it }

    fun cancel() {
        pending = null
    }

    fun consume(request: Request, currentPage: Int, canFocus: Boolean): Boolean {
        if (pending !== request) return false
        pending = null
        return request.destination == currentPage && canFocus
    }
}
