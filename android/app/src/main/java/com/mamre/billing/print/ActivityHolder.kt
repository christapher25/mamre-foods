package com.mamre.billing.print

import android.app.Activity
import java.lang.ref.WeakReference

/** The screen in front, for the one thing that needs it: Android opens its print dialog only from an Activity. */
class ActivityHolder {
    @Volatile private var current: WeakReference<Activity>? = null

    fun set(activity: Activity) { current = WeakReference(activity) }

    /** Forgets [activity], unless a newer one (after a rotation) has already taken its place. */
    fun clear(activity: Activity) { if (current?.get() === activity) current = null }

    fun get(): Activity? = current?.get()
}
