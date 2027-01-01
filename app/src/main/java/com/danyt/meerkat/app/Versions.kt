package com.danyt.meerkat.app

import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.help.News
import com.danyt.meerkat.core.help.Version

/** What every version of the app has brought, the latest one first. Each release adds itself here. */
val Versions = listOf(
    Version(
        name = "0.1.3",
        code = 4,
        about = R.string.news_013,
        news = listOf(
            News(AppIcons.Lan, R.string.news_results, R.string.news_results_text, Routes.LAN),
            News(AppIcons.Search, R.string.news_search, R.string.news_search_text, Routes.FEATURES),
            News(AppIcons.Sheet, R.string.news_sheets, R.string.news_sheets_text),
            News(AppIcons.Grid, R.string.news_edit, R.string.news_edit_text),
            News(AppIcons.Eye, R.string.news_fonts, R.string.news_fonts_text, Routes.SETTINGS),
            News(AppIcons.ServerAdd, R.string.news_dns, R.string.news_dns_text, Routes.DNS_SERVERS),
            News(AppIcons.Reports, R.string.news_selection, R.string.news_selection_text, Routes.REPORTS),
            News(AppIcons.Prompt, R.string.news_tap, R.string.news_tap_text, Routes.TERMINAL),
            News(AppIcons.Speaker, R.string.news_talkback, R.string.news_talkback_text),
        ),
    ),
    Version(
        name = "0.1.2",
        code = 3,
        about = R.string.news_012,
        news = listOf(
            News(AppIcons.Prompt, R.string.feature_terminal_title, R.string.news_terminal_text, Routes.TERMINAL),
            News(AppIcons.Grid, R.string.settings_main_screen, R.string.news_main_screen_text, Routes.SETTINGS),
            News(AppIcons.Bookmark, R.string.news_saved, R.string.news_saved_text),
            News(AppIcons.Copy, R.string.link_open_in, R.string.news_open_in_text),
        ),
    ),
    Version(
        name = "0.1.1",
        code = 2,
        about = R.string.news_011,
        news = listOf(
            News(AppIcons.Terminal, R.string.feature_ssh_title, R.string.news_ssh_text, Routes.SSH),
            News(AppIcons.Plug, R.string.news_telnet, R.string.news_telnet_text, Routes.TOOLS),
            News(AppIcons.Route, R.string.news_links, R.string.news_links_text),
        ),
    ),
    Version(
        name = "0.1.0",
        code = 1,
        about = R.string.news_010,
        news = listOf(
            News(AppIcons.Lan, R.string.news_scanners, R.string.news_scanners_text, Routes.LAN),
            News(AppIcons.Nearby, R.string.feature_nearby_title, R.string.news_nearby_text, Routes.NEARBY),
            News(AppIcons.Hotspot, R.string.feature_hotspot_title, R.string.news_hotspot_text, Routes.HOTSPOT),
            News(AppIcons.Tools, R.string.feature_tools_title, R.string.news_tools_text, Routes.TOOLS),
            News(AppIcons.Reports, R.string.feature_reports_title, R.string.news_reports_text, Routes.REPORTS),
            News(AppIcons.Grid, R.string.dashboard, R.string.news_dashboard_text),
        ),
    ),
)
