package com.widgets.gallery

/** Counts visits within one viewer session. Some app versions only expose captions. */
internal class VideoVisits {
    private var page: Int? = null
    private var caption: String? = null

    fun observe(index: Int?, text: String?): Boolean {
        val previousPage = page
        val previousCaption = caption
        if (index != null) page = index
        if (text != null) caption = text
        return when {
            previousPage != null -> index != null && index != previousPage
            previousCaption == null -> text != null || index != null
            else -> text != null && text != previousCaption
        }
    }

    fun reset() {
        page = null
        caption = null
    }
}
