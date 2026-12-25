package app.maxus9.dash.core

/** Something that stops the app from reading, and that the user can fix. */
enum class Problem { NOT_ALLOWED, BLUETOOTH_OFF, NO_ADAPTER, BAD_ADAPTER, OTHER_CAR }

/** The steps of the setup, in order. [DONE] closes it. */
enum class Step { PLUG, ALLOW, BLUETOOTH, FIND, CONNECT, CAR, DONE }

/** Connection actions shared by the status icon and the adjacent button. */
enum class Chip { LIVE, DEMO, DISCONNECTED, CONNECTING }

/** The seven visual states keep the existing four button and tap behaviours. */
enum class Dial(val chip: Chip) {
    LIVE(Chip.LIVE),
    UNCERTAIN(Chip.LIVE),
    CONNECTING(Chip.CONNECTING),
    STOPPED(Chip.DISCONNECTED),
    CAR_SILENT(Chip.DISCONNECTED),
    ERROR(Chip.DISCONNECTED),
    DEMO(Chip.DEMO)
}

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

    // Share the exact messages with the UI so changes to the wording keep the same dial.
    const val LIVE = "Reading from the car"
    const val UNSURE = "Reading, but the car did not say its model · values may be wrong"
    const val NO_PROFILE = "ELM327 connected · no profile for this car yet"
    const val CONNECTING = "Connecting to the ELM327…"
    const val STOPPED = "Stopped · the ELM327 is free for other apps"
    const val CAR_SILENT = "ELM327 connected, but the car is silent · switch the car to READY"

    /** All failures, including both retry messages and their changing countdowns, share one dial. */
    fun dial(text: String): Dial = when (text) {
        LIVE -> Dial.LIVE
        UNSURE, NO_PROFILE -> Dial.UNCERTAIN
        CONNECTING -> Dial.CONNECTING
        STOPPED -> Dial.STOPPED
        CAR_SILENT -> Dial.CAR_SILENT
        Demo.STATUS -> Dial.DEMO
        else -> Dial.ERROR
    }

    fun link(text: String) = dial(text).chip

    /** Words a status ends with when Connect (or a tap on the status) fixes it. */
    const val TAP = "press Connect"
}
