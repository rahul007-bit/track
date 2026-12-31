package app.track.app

import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes

/** Which heading an icon sits under in the Settings picker. */
enum class LauncherIconGroup(val label: String) {
    SIMPLE("Simple"),
    FUN("Fun"),
}

/** Launcher icon choices; each maps to an activity-alias with its own adaptive icon. */
enum class LauncherIcon(
    val label: String,
    val alias: String,
    @param:ColorRes val backgroundRes: Int,
    @param:DrawableRes val foregroundRes: Int,
    @param:DrawableRes val notificationRes: Int,
    val group: LauncherIconGroup,
) {
    GULLAK(
        "Gullak",
        "app.track.app.LauncherReceipt",
        R.color.icon_gullak_background,
        R.drawable.ic_icon_gullak_foreground,
        R.drawable.ic_notif_gullak,
        LauncherIconGroup.SIMPLE,
    ),
    HINDI_TA(
        "Hindi \u091F",
        "app.track.app.LauncherHindiTa",
        R.color.icon_hindi_ta_background,
        R.drawable.ic_icon_hindi_ta_foreground,
        R.drawable.ic_notif_hindi_ta,
        LauncherIconGroup.SIMPLE,
    ),
    TALLY(
        "Tally marks",
        "app.track.app.LauncherTally",
        R.color.icon_tally_background,
        R.drawable.ic_icon_tally_foreground,
        R.drawable.ic_notif_tally,
        LauncherIconGroup.SIMPLE,
    ),
    LETTER(
        "Letter t",
        "app.track.app.LauncherLetter",
        R.color.icon_letter_background,
        R.drawable.ic_icon_letter_foreground,
        R.drawable.ic_notif_letter,
        LauncherIconGroup.SIMPLE,
    ),
    ACCOUNT_BOOK(
        "Account book",
        "app.track.app.LauncherAccountBook",
        R.color.icon_account_book_background,
        R.drawable.ic_icon_account_book_foreground,
        R.drawable.ic_notif_account_book,
        LauncherIconGroup.SIMPLE,
    ),
    BANKNOTE(
        "Banknote",
        "app.track.app.LauncherBanknote",
        R.color.icon_banknote_background,
        R.drawable.ic_icon_banknote_foreground,
        R.drawable.ic_notif_banknote,
        LauncherIconGroup.SIMPLE,
    ),
    LEDGER(
        "Ledger page",
        "app.track.app.LauncherLedger",
        R.color.icon_ledger_background,
        R.drawable.ic_icon_ledger_foreground,
        R.drawable.ic_notif_ledger,
        LauncherIconGroup.SIMPLE,
    ),
    ELEPHANT(
        "Elephant",
        "app.track.app.LauncherElephant",
        R.color.icon_elephant_background,
        R.drawable.ic_icon_elephant_foreground,
        R.drawable.ic_notif_elephant,
        LauncherIconGroup.FUN,
    ),
    PARROT(
        "Parrot",
        "app.track.app.LauncherParrot",
        R.color.icon_parrot_background,
        R.drawable.ic_icon_parrot_foreground,
        R.drawable.ic_notif_parrot,
        LauncherIconGroup.FUN,
    ),
    OWL(
        "Owl",
        "app.track.app.LauncherOwl",
        R.color.icon_owl_background,
        R.drawable.ic_icon_owl_foreground,
        R.drawable.ic_notif_owl,
        LauncherIconGroup.FUN,
    ),
    MOUSE(
        "Mooshak",
        "app.track.app.LauncherMouse",
        R.color.icon_mouse_background,
        R.drawable.ic_icon_mouse_foreground,
        R.drawable.ic_notif_mouse,
        LauncherIconGroup.FUN,
    ),
    CHAI(
        "Cutting chai",
        "app.track.app.LauncherChai",
        R.color.icon_chai_background,
        R.drawable.ic_icon_chai_foreground,
        R.drawable.ic_notif_chai,
        LauncherIconGroup.FUN,
    ),
    COIN(
        "Old coin",
        "app.track.app.LauncherCoin",
        R.color.icon_coin_background,
        R.drawable.ic_icon_coin_foreground,
        R.drawable.ic_notif_coin,
        LauncherIconGroup.FUN,
    ),
    BIRD(
        "Note bird",
        "app.track.app.LauncherBird",
        R.color.icon_bird_background,
        R.drawable.ic_icon_bird_foreground,
        R.drawable.ic_notif_bird,
        LauncherIconGroup.FUN,
    ),
    TICKET(
        "Bus ticket",
        "app.track.app.LauncherTicket",
        R.color.icon_ticket_background,
        R.drawable.ic_icon_ticket_foreground,
        R.drawable.ic_notif_ticket,
        LauncherIconGroup.FUN,
    ),
    ;

    companion object {
        internal const val PREFS_NAME = "track_prefs"
        internal const val KEY_ICON = "launcher_icon"

        /** Icons dropped in 0.5.2. Their aliases stay in the manifest and show the default icon. */
        val legacyAliases = listOf(
            "app.track.app.LauncherWallet",
            "app.track.app.LauncherPiggy",
            "app.track.app.LauncherMagnifier",
        )

        fun fromStored(name: String?): LauncherIcon = entries.firstOrNull { it.name == name } ?: GULLAK

        /** Reads the saved choice directly so workers and receivers work without the UI. */
        fun load(context: Context): LauncherIcon = fromStored(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_ICON, null),
        )

        /** Small notification icon for the saved choice; falls back to GULLAK. */
        fun notificationSmallIcon(context: Context): Int = load(context).notificationRes
    }
}
