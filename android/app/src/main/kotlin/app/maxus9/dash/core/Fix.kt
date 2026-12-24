package app.maxus9.dash.core

/** Something that stops the app from reading, and that the user can fix. */
enum class Problem { NOT_ALLOWED, BLUETOOTH_OFF, NO_ADAPTER, BAD_ADAPTER, OTHER_CAR }

/** The steps of the setup, in order. [DONE] closes it. */
enum class Step { PLUG, ALLOW, BLUETOOTH, FIND, CONNECT, CAR, DONE }

/** Where each problem is fixed, and when the app may take the user there. No Android in here. */
object Fix {
    /** The setup step that fixes [p]. */
    fun step(p: Problem) = when (p) {
        Problem.NOT_ALLOWED -> Step.ALLOW
        Problem.BLUETOOTH_OFF -> Step.BLUETOOTH
        Problem.NO_ADAPTER, Problem.BAD_ADAPTER -> Step.FIND
        Problem.OTHER_CAR -> Step.CAR
    }

    /**
     * The first step still to do. [linked] = an ELM327 answers, [carKnown] = the car was
     * found or chosen during this setup.
     */
    fun next(allowed: Boolean, bluetoothOn: Boolean, chosen: Boolean, linked: Boolean, carKnown: Boolean) = when {
        !allowed -> Step.ALLOW
        !bluetoothOn -> Step.BLUETOOTH
        !chosen -> Step.FIND
        !linked -> Step.CONNECT
        !carKnown -> Step.CAR
        else -> Step.DONE
    }

    /** The setup opens by itself on a first start only: never for someone who already has an adapter. */
    fun firstStart(setupDone: Boolean, adapterSaved: Boolean) = !setupDone && !adapterSaved

    /**
     * A screen may change by itself only right after the user did something (Read, a tap,
     * the first start). A reconnect while driving keeps the page.
     */
    fun opens(userAction: Boolean) = userAction

    /** After this many refusals Android stops asking, so the app opens its system page instead. */
    fun toSystemPage(refusals: Int) = refusals >= 2

    /** Words a status ends with when a tap fixes it. */
    const val TAP = "tap to fix"
}
