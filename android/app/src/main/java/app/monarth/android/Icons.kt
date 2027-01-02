package app.monarth.android

// Written by design/icons/icons.py: change the icons there.

import androidx.compose.ui.graphics.vector.ImageVector

/** Monarth's own icons: one line, 2 of 24 wide, with round ends and soft corners. */
object Ic {
    val close: ImageVector by lazy { glyph("close", "M6.5 6.5l11 11M17.5 6.5l-11 11", "", "") }
    val check: ImageVector by lazy { glyph("check", "M5 12.7l4.5 4.5L19 7.5", "", "") }
    val plus: ImageVector by lazy { glyph("plus", "M12 5v14M5 12h14", "", "") }
    val minus: ImageVector by lazy { glyph("minus", "M5 12h14", "", "") }
    val chevronDown: ImageVector by lazy { glyph("chevronDown", "M6.5 9.5l5.5 5.5 5.5-5.5", "", "") }
    val chevronUp: ImageVector by lazy { glyph("chevronUp", "M6.5 14.5L12 9l5.5 5.5", "", "") }
    val chevronRight: ImageVector by lazy { glyph("chevronRight", "M9.5 6.5l5.5 5.5-5.5 5.5", "", "") }
    val back: ImageVector by lazy { glyph("back", "M10.5 5.5L4 12l6.5 6.5M4.5 12H20", "", "") }
    val arrowDown: ImageVector by lazy { glyph("arrowDown", "M12 4.5v15M6 13.5l6 6 6-6", "", "") }
    val unfold: ImageVector by lazy { glyph("unfold", "M8 9.5l4-4 4 4M8 14.5l4 4 4-4", "", "") }
    val sort: ImageVector by lazy { glyph("sort", "M8 19V5M4.5 8.5L8 5l3.5 3.5M16 5v14M12.5 15.5L16 19l3.5-3.5", "", "") }
    val slide: ImageVector by lazy { glyph("slide", "M5 8h14M15.5 4.5L19 8l-3.5 3.5M19 16H5M8.5 12.5L5 16l3.5 3.5", "", "") }
    val undo: ImageVector by lazy { glyph("undo", "M8.5 5l-4 4 4 4M5 9h8.5a5.5 5.5 0 0 1 0 11H9", "", "") }
    val refresh: ImageVector by lazy { glyph("refresh", "M19.5 12a7.5 7.5 0 1 1-2.2-5.3L19.5 9M19.5 4.5V9H15", "", "") }
    val replay: ImageVector by lazy { glyph("replay", "M4.5 12a7.5 7.5 0 1 0 2.2-5.3L4.5 9M4.5 4.5V9H9", "", "") }
    val expand: ImageVector by lazy { glyph("expand", "M14.5 4H20v5.5M20 4l-6 6M9.5 20H4v-5.5M4 20l6-6", "", "") }
    val rotate: ImageVector by lazy { glyph("rotate", "M10.5 6.5h3a2 2 0 0 1 2 2v7a2 2 0 0 1 -2 2h-3a2 2 0 0 1 -2 -2v-7a2 2 0 0 1 2 -2zM16.5 2.8a9.8 9.8 0 0 1 4.6 5.7M21.6 5.2l-.5 3.3-3.2-.9M7.5 21.2a9.8 9.8 0 0 1-4.6-5.7M2.4 18.8l.5-3.3 3.2.9", "", "") }
    val search: ImageVector by lazy { glyph("search", "M4.5 10.8a6.3 6.3 0 1 0 12.6 0a6.3 6.3 0 1 0 -12.6 0zM15.5 15.5l4.5 4.5", "", "") }
    val more: ImageVector by lazy { glyph("more", "", "M4.8 12a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0zM11.3 12a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0zM17.8 12a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0z", "") }
    val moreV: ImageVector by lazy { glyph("moreV", "", "M11.3 5.5a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0zM11.3 12a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0zM11.3 18.5a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0z", "") }
    val sliders: ImageVector by lazy { glyph("sliders", "M4 7h8.5M17.5 7H20M4 17h2.5M11.5 17H20M12.5 7a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0zM6.5 17a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z", "", "") }
    val list: ImageVector by lazy { glyph("list", "M9 6.5h11M9 12h11M9 17.5h11M4.5 6.5h.01M4.5 12h.01M4.5 17.5h.01", "", "") }
    val share: ImageVector by lazy { glyph("share", "M12 14.5V4M8 7.5l4-4 4 4M7.5 11H7a2.5 2.5 0 0 0-2.5 2.5V18A2.5 2.5 0 0 0 7 20.5h10a2.5 2.5 0 0 0 2.5-2.5v-4.5A2.5 2.5 0 0 0 17 11h-.5", "", "") }
    val signOut: ImageVector by lazy { glyph("signOut", "M10 4H7a3 3 0 0 0-3 3v10a3 3 0 0 0 3 3h3M15.5 8l4 4-4 4M19 12H9.5", "", "") }
    val home: ImageVector by lazy { glyph("home", "", "", "M3 10.6a3 3 0 0 1 1.2-2.4l6-4.5a3 3 0 0 1 3.6 0l6 4.5a3 3 0 0 1 1.2 2.4V18a3.5 3.5 0 0 1-3.5 3.5h-2a.8.8 0 0 1-.8-.8V17a2.7 2.7 0 0 0-5.4 0v3.7a.8.8 0 0 1-.8.8h-2A3.5 3.5 0 0 1 3 18z") }
    val homeLine: ImageVector by lazy { glyph("homeLine", "M4 10.9a2 2 0 0 1 .8-1.6l6-4.5a2 2 0 0 1 2.4 0l6 4.5a2 2 0 0 1 .8 1.6V18a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 18zM9.5 20v-3.5a2.5 2.5 0 0 1 5 0V20", "", "") }
    val libraries: ImageVector by lazy { glyph("libraries", "", "M4.6 5h1.2a0.6 0.6 0 0 1 0.6 0.6v12.8a0.6 0.6 0 0 1 -0.6 0.6h-1.2a0.6 0.6 0 0 1 -0.6 -0.6v-12.8a0.6 0.6 0 0 1 0.6 -0.6zM10.4 5h1.2a0.6 0.6 0 0 1 0.6 0.6v12.8a0.6 0.6 0 0 1 -0.6 0.6h-1.2a0.6 0.6 0 0 1 -0.6 -0.6v-12.8a0.6 0.6 0 0 1 0.6 -0.6zM15.7 6.3l2.3-.6 3 12.4-2.3.6z", "") }
    val settings: ImageVector by lazy { glyph("settings", "", "", "M12 2.25L12.63 2.32L13.23 2.65L13.68 3.57L14.01 4.49L14.41 4.9L14.85 5.12L15.32 5.27L15.89 5.27L16.78 4.85L17.74 4.52L18.4 4.71L18.89 5.11L19.29 5.6L19.48 6.26L19.15 7.22L18.73 8.11L18.73 8.68L18.88 9.15L19.1 9.59L19.51 9.99L20.43 10.32L21.35 10.77L21.68 11.37L21.75 12L21.68 12.63L21.35 13.23L20.43 13.68L19.51 14.01L19.1 14.41L18.88 14.85L18.73 15.32L18.73 15.89L19.15 16.78L19.48 17.74L19.29 18.4L18.89 18.89L18.4 19.29L17.74 19.48L16.78 19.15L15.89 18.73L15.32 18.73L14.85 18.88L14.41 19.1L14.01 19.51L13.68 20.43L13.23 21.35L12.63 21.68L12 21.75L11.37 21.68L10.77 21.35L10.32 20.43L9.99 19.51L9.59 19.1L9.15 18.88L8.68 18.73L8.11 18.73L7.22 19.15L6.26 19.48L5.6 19.29L5.11 18.89L4.71 18.4L4.52 17.74L4.85 16.78L5.27 15.89L5.27 15.32L5.12 14.85L4.9 14.41L4.49 14.01L3.57 13.68L2.65 13.23L2.32 12.63L2.25 12L2.32 11.37L2.65 10.77L3.57 10.32L4.49 9.99L4.9 9.59L5.12 9.15L5.27 8.68L5.27 8.11L4.85 7.22L4.52 6.26L4.71 5.6L5.11 5.11L5.6 4.71L6.26 4.52L7.22 4.85L8.11 5.27L8.68 5.27L9.15 5.12L9.59 4.9L9.99 4.49L10.32 3.57L10.77 2.65L11.37 2.32zM8.9 12a3.1 3.1 0 1 0 6.2 0a3.1 3.1 0 1 0 -6.2 0z") }
    val checkCircle: ImageVector by lazy { glyph("checkCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM8 12.4l2.8 2.8L16 9.7", "", "") }
    val checkCircleFill: ImageVector by lazy { glyph("checkCircleFill", "", "", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0zM7.09 13.01A1 1 0 0 1 8.51 11.59L10.68 13.77L15.37 8.81A1 1 0 0 1 16.83 10.19L11.43 15.89A1 1 0 0 1 9.99 15.91z") }
    val xCircle: ImageVector by lazy { glyph("xCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM9 9l6 6M15 9l-6 6", "", "") }
    val xCircleFill: ImageVector by lazy { glyph("xCircleFill", "", "", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0zM8.09 9.51A1 1 0 0 1 9.51 8.09L12 10.59L14.49 8.09A1 1 0 0 1 15.91 9.51L13.41 12L15.91 14.49A1 1 0 0 1 14.49 15.91L12 13.41L9.51 15.91A1 1 0 0 1 8.09 14.49L10.59 12z") }
    val plusCircleFill: ImageVector by lazy { glyph("plusCircleFill", "", "", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0zM11 7.6A1 1 0 0 1 13 7.6L13 11L16.4 11A1 1 0 0 1 16.4 13L13 13L13 16.4A1 1 0 0 1 11 16.4L11 13L7.6 13A1 1 0 0 1 7.6 11L11 11z") }
    val minusCircle: ImageVector by lazy { glyph("minusCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM8 12h8", "", "") }
    val stopCircle: ImageVector by lazy { glyph("stopCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M10.6 10.2h2.8a0.4 0.4 0 0 1 0.4 0.4v2.8a0.4 0.4 0 0 1 -0.4 0.4h-2.8a0.4 0.4 0 0 1 -0.4 -0.4v-2.8a0.4 0.4 0 0 1 0.4 -0.4z", "") }
    val info: ImageVector by lazy { glyph("info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 11.2v5M12 7.8h.01", "", "") }
    val playCircle: ImageVector by lazy { glyph("playCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M10.7 9.6v4.8l3.9-2.4z", "") }
    val block: ImageVector by lazy { glyph("block", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM5.8 5.8l12.4 12.4", "", "") }
    val clock: ImageVector by lazy { glyph("clock", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 7v5.2l3.4 2", "", "") }
    val warning: ImageVector by lazy { glyph("warning", "M10.4 4.6L3 17.4a1.9 1.9 0 0 0 1.6 2.8h14.8a1.9 1.9 0 0 0 1.6-2.8L13.6 4.6a1.85 1.85 0 0 0-3.2 0zM12 9.5v4.2M12 16.9h.01", "", "") }
    val hourglass: ImageVector by lazy { glyph("hourglass", "M7 3.5h10M7 20.5h10M8 3.5v3C8 9 12 10 12 12C12 10 16 9 16 6.5v-3M8 20.5v-3C8 15 12 14 12 12C12 14 16 15 16 17.5v3", "", "") }
    val wifiOff: ImageVector by lazy { glyph("wifiOff", "M4.5 4.5l15 15M2.8 9.6a13.5 13.5 0 0 1 3.7-2.5M11 5.6a13.5 13.5 0 0 1 10.2 4M6 13.2a9 9 0 0 1 4-2.2M15.3 11.7a9 9 0 0 1 2.7 1.5M9.2 16.5a4.6 4.6 0 0 1 4-1.2M12 19.8h.01", "", "") }
    val heart: ImageVector by lazy { glyph("heart", "", "M12 20.2C5.6 15.7 3 12.5 3 8.9A4.9 4.9 0 0 1 12 6.2A4.9 4.9 0 0 1 21 8.9C21 12.5 18.4 15.7 12 20.2z", "") }
    val heartLine: ImageVector by lazy { glyph("heartLine", "M12 20.2C5.6 15.7 3 12.5 3 8.9A4.9 4.9 0 0 1 12 6.2A4.9 4.9 0 0 1 21 8.9C21 12.5 18.4 15.7 12 20.2z", "", "") }
    val heartOff: ImageVector by lazy { glyph("heartOff", "M12 20.2C5.6 15.7 3 12.5 3 8.9A4.9 4.9 0 0 1 12 6.2A4.9 4.9 0 0 1 21 8.9C21 12.5 18.4 15.7 12 20.2zM4.5 4.5l15 15", "", "") }
    val thumbDown: ImageVector by lazy { glyph("thumbDown", "M7.5 4.5v9H5A1.5 1.5 0 0 1 3.5 12V6A1.5 1.5 0 0 1 5 4.5zM7.5 13.5l3.6 6.3c1.5 0 2.4-1 2.4-2.4v-2.9H18a2 2 0 0 0 2-2.4l-1.2-6a2 2 0 0 0-2-1.6H7.5", "", "") }
    val bell: ImageVector by lazy { glyph("bell", "M10 21h4", "M6 10a6 6 0 0 1 12 0c0 4 1 5.4 1.9 6.5a.9.9 0 0 1-.7 1.5H4.8a.9.9 0 0 1-.7-1.5C5 15.4 6 14 6 10z", "") }
    val bellLine: ImageVector by lazy { glyph("bellLine", "M6 10a6 6 0 0 1 12 0c0 4 1 5.4 1.9 6.5a.9.9 0 0 1-.7 1.5H4.8a.9.9 0 0 1-.7-1.5C5 15.4 6 14 6 10zM10 21h4", "", "") }
    val bellOff: ImageVector by lazy { glyph("bellOff", "M6 10a6 6 0 0 1 12 0c0 4 1 5.4 1.9 6.5a.9.9 0 0 1-.7 1.5H4.8a.9.9 0 0 1-.7-1.5C5 15.4 6 14 6 10zM10 21h4M4.5 4.5l15 15", "", "") }
    val bookmark: ImageVector by lazy { glyph("bookmark", "", "M6.5 6A2.5 2.5 0 0 1 9 3.5h6A2.5 2.5 0 0 1 17.5 6v13.3a.8.8 0 0 1-1.25.66L12 17l-4.25 2.96a.8.8 0 0 1-1.25-.66z", "") }
    val bookmarkLine: ImageVector by lazy { glyph("bookmarkLine", "M6.5 6A2.5 2.5 0 0 1 9 3.5h6A2.5 2.5 0 0 1 17.5 6v13.3a.8.8 0 0 1-1.25.66L12 17l-4.25 2.96a.8.8 0 0 1-1.25-.66z", "", "") }
    val sparkles: ImageVector by lazy { glyph("sparkles", "M18.5 15.5v4M16.5 17.5h4", "M10.5 5C11.2 9 12.8 10.6 16.8 11.3C12.8 12 11.2 13.6 10.5 17.6C9.8 13.6 8.2 12 4.2 11.3C8.2 10.6 9.8 9 10.5 5z", "") }
    val download: ImageVector by lazy { glyph("download", "M12 4v11M7 10.5l5 5 5-5M5 20h14", "", "") }
    val downloadCircle: ImageVector by lazy { glyph("downloadCircle", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 7.5v8.8M8.5 12.9l3.5 3.5 3.5-3.5", "", "") }
    val downloadCircleFill: ImageVector by lazy { glyph("downloadCircleFill", "", "", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0zM7.69 13.51A1 1 0 0 1 9.11 12.09L11 13.99L11 7.4A1 1 0 0 1 13 7.4L13 13.99L14.89 12.09A1 1 0 0 1 16.31 13.51L12.71 17.11A1 1 0 0 1 11.29 17.11z") }
    val downloaded: ImageVector by lazy { glyph("downloaded", "M5 10.5l4.5 4.5L19 5.5M5 20h14", "", "") }
    val cloud: ImageVector by lazy { glyph("cloud", "M7 18.5h10.5a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.4 9.1A4.75 4.75 0 0 0 7 18.5z", "", "") }
    val cloudAdd: ImageVector by lazy { glyph("cloudAdd", "M7 18.5h10.5a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.4 9.1A4.75 4.75 0 0 0 7 18.5zM12 10.6v4.6M9.7 12.9h4.6", "", "") }
    val cloudDown: ImageVector by lazy { glyph("cloudDown", "M6.6 17A4.6 4.6 0 0 1 7.3 7.9A5.6 5.6 0 0 1 18 9.3A4 4 0 0 1 17.8 17M12 11.5V20M8.8 17l3.2 3.2 3.2-3.2", "", "") }
    val server: ImageVector by lazy { glyph("server", "M6.5 4h11a2.5 2.5 0 0 1 2.5 2.5v2a2.5 2.5 0 0 1 -2.5 2.5h-11a2.5 2.5 0 0 1 -2.5 -2.5v-2a2.5 2.5 0 0 1 2.5 -2.5zM6.5 13h11a2.5 2.5 0 0 1 2.5 2.5v2a2.5 2.5 0 0 1 -2.5 2.5h-11a2.5 2.5 0 0 1 -2.5 -2.5v-2a2.5 2.5 0 0 1 2.5 -2.5zM8 7.5h.01M8 16.5h.01", "", "") }
    val storage: ImageVector by lazy { glyph("storage", "M4.5 6.5a7.5 3 0 1 0 15 0a7.5 3 0 1 0-15 0M4.5 6.5v11a7.5 3 0 0 0 15 0v-11M4.5 12a7.5 3 0 0 0 15 0", "", "") }
    val person: ImageVector by lazy { glyph("person", "M8 8a4 4 0 1 0 8 0a4 4 0 1 0 -8 0zM4.5 20.3a7.5 6.3 0 0 1 15 0", "", "") }
    val people: ImageVector by lazy { glyph("people", "M5.5 8.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0zM3 19.5a6 5.5 0 0 1 12 0M15.7 5.2a3.5 3.5 0 0 1 0 6.6M17.6 14.3a6 5.5 0 0 1 3.4 5.2", "", "") }
    val lock: ImageVector by lazy { glyph("lock", "M8 10.5h8a3 3 0 0 1 3 3v4a3 3 0 0 1 -3 3h-8a3 3 0 0 1 -3 -3v-4a3 3 0 0 1 3 -3zM8 10.5V8a4 4 0 0 1 8 0v2.5", "", "") }
    val unlock: ImageVector by lazy { glyph("unlock", "M8 10.5h8a3 3 0 0 1 3 3v4a3 3 0 0 1 -3 3h-8a3 3 0 0 1 -3 -3v-4a3 3 0 0 1 3 -3zM8 10.5V8a4 4 0 0 1 7.7-1.5", "", "") }
    val eye: ImageVector by lazy { glyph("eye", "M2.8 12C4.7 8 8 5.8 12 5.8C16 5.8 19.3 8 21.2 12C19.3 16 16 18.2 12 18.2C8 18.2 4.7 16 2.8 12zM9.3 12a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0z", "", "") }
    val eyeOff: ImageVector by lazy { glyph("eyeOff", "M2.8 12C4.7 8 8 5.8 12 5.8C16 5.8 19.3 8 21.2 12C19.3 16 16 18.2 12 18.2C8 18.2 4.7 16 2.8 12zM9.3 12a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0zM4.5 4.5l15 15", "", "") }
    val edit: ImageVector by lazy { glyph("edit", "M4.5 19.5l.9-4L15.8 5.1a2.15 2.15 0 0 1 3.05 3.05L8.5 18.6zM13.7 7.2l3 3", "", "") }
    val trash: ImageVector by lazy { glyph("trash", "M4.5 7h15M9.5 7V5.5A1.5 1.5 0 0 1 11 4h2a1.5 1.5 0 0 1 1.5 1.5V7M6.5 7l.75 11.1A2 2 0 0 0 9.25 20h5.5a2 2 0 0 0 2-1.9L17.5 7M10.2 11v5M13.8 11v5", "", "") }
    val touch: ImageVector by lazy { glyph("touch", "M9 12.5V5.8a1.8 1.8 0 0 1 3.6 0V11l4.2.9a2.6 2.6 0 0 1 2 3l-.5 3a3 3 0 0 1-3 2.6h-2.6a3.5 3.5 0 0 1-2.8-1.4L6 14.6a1.6 1.6 0 0 1 2.3-2.2z", "", "") }
    val phone: ImageVector by lazy { glyph("phone", "M9.5 2.5h5a3 3 0 0 1 3 3v13a3 3 0 0 1 -3 3h-5a3 3 0 0 1 -3 -3v-13a3 3 0 0 1 3 -3zM11 18.2h2", "", "") }
    val calendar: ImageVector by lazy { glyph("calendar", "M7 5h10a3.5 3.5 0 0 1 3.5 3.5v8.5a3.5 3.5 0 0 1 -3.5 3.5h-10a3.5 3.5 0 0 1 -3.5 -3.5v-8.5a3.5 3.5 0 0 1 3.5 -3.5zM3.5 10h17M8 3v4M16 3v4", "", "") }
    val doc: ImageVector by lazy { glyph("doc", "M6 5.5A2.5 2.5 0 0 1 8.5 3h4.7a2 2 0 0 1 1.4.6l2.8 2.8a2 2 0 0 1 .6 1.4v10.7a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 18.5zM9.5 12.5h5M9.5 16.5h3.5", "", "") }
    val speed: ImageVector by lazy { glyph("speed", "M5.2 18.5a9 9 0 1 1 13.6 0M12 14l4-4.7", "M11.5 14a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0z", "") }
    val sun: ImageVector by lazy { glyph("sun", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0zM19.9 12L21.4 12M17.59 17.59L18.65 18.65M12 19.9L12 21.4M6.41 17.59L5.35 18.65M4.1 12L2.6 12M6.41 6.41L5.35 5.35M12 4.1L12 2.6M17.59 6.41L18.65 5.35", "", "") }
    val sunLow: ImageVector by lazy { glyph("sunLow", "M8.6 12a3.4 3.4 0 1 0 6.8 0a3.4 3.4 0 1 0 -6.8 0zM19.6 12h.01M17.37 17.37h.01M12 19.6h.01M6.63 17.37h.01M4.4 12h.01M6.63 6.63h.01M12 4.4h.01M17.37 6.63h.01", "", "") }
    val textSize: ImageVector by lazy { glyph("textSize", "M3 18L8 6l5 12M4.7 14h6.6M14.7 18l3-7.2 3 7.2M15.8 15.6h3.8", "", "") }
    val textUp: ImageVector by lazy { glyph("textUp", "M3.5 18L8.5 6l5 12M5.2 14h6.6M18 6v6M15 9h6", "", "") }
    val textDown: ImageVector by lazy { glyph("textDown", "M3.5 18L8.5 6l5 12M5.2 14h6.6M15 9h6", "", "") }
    val film: ImageVector by lazy { glyph("film", "M7 4.5h10a3.5 3.5 0 0 1 3.5 3.5v8a3.5 3.5 0 0 1 -3.5 3.5h-10a3.5 3.5 0 0 1 -3.5 -3.5v-8a3.5 3.5 0 0 1 3.5 -3.5zM8 4.5v15M16 4.5v15M3.5 12H8M16 12h4.5", "", "") }
    val tv: ImageVector by lazy { glyph("tv", "M6.2 4.5h11.6a3.2 3.2 0 0 1 3.2 3.2v6.1a3.2 3.2 0 0 1 -3.2 3.2h-11.6a3.2 3.2 0 0 1 -3.2 -3.2v-6.1a3.2 3.2 0 0 1 3.2 -3.2zM8.5 20.5h7", "", "") }
    val shows: ImageVector by lazy { glyph("shows", "M6.5 5h11a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-11a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5z", "M10.7 9.9v4.2l3.4-2.1z", "") }
    val liveTv: ImageVector by lazy { glyph("liveTv", "M6.2 8h11.6a3.2 3.2 0 0 1 3.2 3.2v5.6a3.2 3.2 0 0 1 -3.2 3.2h-11.6a3.2 3.2 0 0 1 -3.2 -3.2v-5.6a3.2 3.2 0 0 1 3.2 -3.2zM8 3.5l4 4.5 4-4.5", "", "") }
    val video: ImageVector by lazy { glyph("video", "M5.5 6.5h7a3 3 0 0 1 3 3v5a3 3 0 0 1 -3 3h-7a3 3 0 0 1 -3 -3v-5a3 3 0 0 1 3 -3zM15.5 11.2l3.9-2.6a.75.75 0 0 1 1.15.62v5.56a.75.75 0 0 1-1.15.62l-3.9-2.6", "", "") }
    val episodes: ImageVector by lazy { glyph("episodes", "M9.7 3.5h7.6a3.2 3.2 0 0 1 3.2 3.2v6.6a3.2 3.2 0 0 1 -3.2 3.2h-7.6a3.2 3.2 0 0 1 -3.2 -3.2v-6.6a3.2 3.2 0 0 1 3.2 -3.2zM16.5 20.5H7A3.5 3.5 0 0 1 3.5 17V7.5", "M12.2 8.2v3.6l3-1.8z", "") }
    val similar: ImageVector by lazy { glyph("similar", "M11 8h6.5a3 3 0 0 1 3 3v6.5a3 3 0 0 1 -3 3h-6.5a3 3 0 0 1 -3 -3v-6.5a3 3 0 0 1 3 -3zM4.9 15.7a2.5 2.5 0 0 1-1.4-2.2v-7a3 3 0 0 1 3-3h7a2.5 2.5 0 0 1 2.2 1.4", "", "") }
    val subtitles: ImageVector by lazy { glyph("subtitles", "M6.5 5h11a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-11a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5zM7 11.5h4M14.3 11.5H17M7 15h2.5M12.8 15H17", "", "") }
    val subtitlesFill: ImageVector by lazy { glyph("subtitlesFill", "", "", "M6.5 4h11a4.5 4.5 0 0 1 4.5 4.5v7a4.5 4.5 0 0 1 -4.5 4.5h-11a4.5 4.5 0 0 1 -4.5 -4.5v-7a4.5 4.5 0 0 1 4.5 -4.5zM11 10.5A1 1 0 0 1 11 12.5L7 12.5A1 1 0 0 1 7 10.5zM17 10.5A1 1 0 0 1 17 12.5L14.3 12.5A1 1 0 0 1 14.3 10.5zM9.5 14A1 1 0 0 1 9.5 16L7 16A1 1 0 0 1 7 14zM17 14A1 1 0 0 1 17 16L12.8 16A1 1 0 0 1 12.8 14z") }
    val pip: ImageVector by lazy { glyph("pip", "M6.5 5h11a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-11a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5z", "M13.5 12.6h3a0.5 0.5 0 0 1 0.5 0.5v1.4a0.5 0.5 0 0 1 -0.5 0.5h-3a0.5 0.5 0 0 1 -0.5 -0.5v-1.4a0.5 0.5 0 0 1 0.5 -0.5z", "") }
    val quality: ImageVector by lazy { glyph("quality", "M6.5 5h11a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-11a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5zM7 9.7v4.6M10.7 9.7v4.6M7 12h3.7M14 9.7v4.6h.9a2.3 2.3 0 0 0 0-4.6z", "", "") }
    val cast: ImageVector by lazy { glyph("cast", "M3.5 8v-.5A2.5 2.5 0 0 1 6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19h-3M3.5 15.2A3.8 3.8 0 0 1 7.3 19M3.5 11.4a7.6 7.6 0 0 1 7.6 7.6M3.6 18.9h.01", "", "") }
    val castOn: ImageVector by lazy { glyph("castOn", "M3.5 8v-.5A2.5 2.5 0 0 1 6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19h-3M3.5 15.2A3.8 3.8 0 0 1 7.3 19M3.5 11.4a7.6 7.6 0 0 1 7.6 7.6M3.6 18.9h.01", "M9.5 9h7v6h-2.3A11 11 0 0 0 9.5 9.9z", "") }
    val photo: ImageVector by lazy { glyph("photo", "M7 4.5h10a3.5 3.5 0 0 1 3.5 3.5v8a3.5 3.5 0 0 1 -3.5 3.5h-10a3.5 3.5 0 0 1 -3.5 -3.5v-8a3.5 3.5 0 0 1 3.5 -3.5zM4 16.6l3.6-3.4a1.8 1.8 0 0 1 2.5 0l5.9 5.9M13.3 16.3l1.4-1.3a1.8 1.8 0 0 1 2.4 0l3 2.8", "M14.1 9.4a0.7 0.7 0 1 0 1.4 0a0.7 0.7 0 1 0 -1.4 0z", "") }
    val photos: ImageVector by lazy { glyph("photos", "M9.7 3.5h7.6a3.2 3.2 0 0 1 3.2 3.2v6.6a3.2 3.2 0 0 1 -3.2 3.2h-7.6a3.2 3.2 0 0 1 -3.2 -3.2v-6.6a3.2 3.2 0 0 1 3.2 -3.2zM16.5 20.5H7A3.5 3.5 0 0 1 3.5 17V7.5M7 13.8l2.7-2.5a1.7 1.7 0 0 1 2.3 0l5 4.8", "M15.1 8a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0z", "") }
    val folder: ImageVector by lazy { glyph("folder", "M3.5 8A2.5 2.5 0 0 1 6 5.5h2.8a2 2 0 0 1 1.5.7l.9 1.1a2 2 0 0 0 1.5.7H18a2.5 2.5 0 0 1 2.5 2.5V16a2.5 2.5 0 0 1-2.5 2.5H6A2.5 2.5 0 0 1 3.5 16z", "", "") }
    val book: ImageVector by lazy { glyph("book", "M12 7C10.2 5.5 7.6 5 4.8 5A1.3 1.3 0 0 0 3.5 6.3v10.4A1.3 1.3 0 0 0 4.8 18C7.6 18 10.2 18.5 12 20C13.8 18.5 16.4 18 19.2 18a1.3 1.3 0 0 0 1.3-1.3V6.3A1.3 1.3 0 0 0 19.2 5C16.4 5 13.8 5.5 12 7zM12 7v13", "", "") }
    val play: ImageVector by lazy { glyph("play", "", "M8.5 5.8v12.4l9.8-6.2z", "") }
    val pause: ImageVector by lazy { glyph("pause", "", "M7.5 5.8h2.4v12.4H7.5zM14.1 5.8h2.4v12.4h-2.4z", "") }
    val stop: ImageVector by lazy { glyph("stop", "", "M8 7.2h8a0.8 0.8 0 0 1 0.8 0.8v8a0.8 0.8 0 0 1 -0.8 0.8h-8a0.8 0.8 0 0 1 -0.8 -0.8v-8a0.8 0.8 0 0 1 0.8 -0.8z", "") }
    val skipPrev: ImageVector by lazy { glyph("skipPrev", "M6.3 6.5v11", "M17.5 7v10l-7.6-5z", "") }
    val skipNext: ImageVector by lazy { glyph("skipNext", "M17.7 6.5v11", "M6.5 7v10l7.6-5z", "") }
    val forward: ImageVector by lazy { glyph("forward", "", "M5 7.6v8.8l5.8-4.4zM13.2 7.6v8.8l5.8-4.4z", "") }
    val shuffle: ImageVector by lazy { glyph("shuffle", "M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3", "", "") }
    val repeat: ImageVector by lazy { glyph("repeat", "M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3", "", "") }
    val repeatOne: ImageVector by lazy { glyph("repeatOne", "M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3M11 10.6l1.4-1v4.8", "", "") }
    val music: ImageVector by lazy { glyph("music", "M9 17.5V7.1a2 2 0 0 1 1.6-2l6-1.2A2 2 0 0 1 19 5.9v9.6M4 17.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0zM14 15.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z", "", "") }
    val musicVideo: ImageVector by lazy { glyph("musicVideo", "M6.5 5h11a3.5 3.5 0 0 1 3.5 3.5v7a3.5 3.5 0 0 1 -3.5 3.5h-11a3.5 3.5 0 0 1 -3.5 -3.5v-7a3.5 3.5 0 0 1 3.5 -3.5zM11.3 14.5V9.2l3.6-.9v4.9M8.5 14.5a1.4 1.4 0 1 0 2.8 0a1.4 1.4 0 1 0 -2.8 0zM12.1 13.2a1.4 1.4 0 1 0 2.8 0a1.4 1.4 0 1 0 -2.8 0z", "", "") }
    val album: ImageVector by lazy { glyph("album", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM9.4 12a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0z", "", "") }
    val playlist: ImageVector by lazy { glyph("playlist", "M4 6h11.5M4 11h8M4 16h5M17 17.3V8.2c.5 1.6 1.7 2.4 3.5 2.6M12.4 17.3a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0 -4.6 0z", "", "") }
    val queueAdd: ImageVector by lazy { glyph("queueAdd", "M4 6.5h14M4 11.5h9M4 16.5h6M17.5 13v7M14 16.5h7", "", "") }
    val playNext: ImageVector by lazy { glyph("playNext", "M12 6.5h8M4 12h16M4 17.5h11", "M5 4.9v3.2l2.6-1.6z", "") }
    val clear: ImageVector by lazy { glyph("clear", "M4 6.5h16M4 12h9M4 17.5h6M15.5 14.5l5 5M20.5 14.5l-5 5", "", "") }
    val lyrics: ImageVector by lazy { glyph("lyrics", "M7 3.5h10a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4h-5.2l-3.7 3.1c-.5.42-1.1.1-1.1-.5v-2.6a4 4 0 0 1-4-4v-6a4 4 0 0 1 4-4zM7.4 8.8h9.2M7.4 12.3h5", "", "") }
    val mix: ImageVector by lazy { glyph("mix", "M3 12a5.7 5.7 0 1 0 11.4 0a5.7 5.7 0 1 0 -11.4 0zM9.6 12a5.7 5.7 0 1 0 11.4 0a5.7 5.7 0 1 0 -11.4 0z", "M12 7.6a5.7 5.7 0 0 1 0 8.8a5.7 5.7 0 0 1 0-8.8z", "") }
    val radio: ImageVector by lazy { glyph("radio", "M8.1 15.9a5.5 5.5 0 0 1 0-7.8M15.9 8.1a5.5 5.5 0 0 1 0 7.8M5 19a9.9 9.9 0 0 1 0-14M19 5a9.9 9.9 0 0 1 0 14", "M11.1 12a0.9 0.9 0 1 0 1.8 0a0.9 0.9 0 1 0 -1.8 0z", "") }
    val wave: ImageVector by lazy { glyph("wave", "M4 10.2v3.6M8 6.5v11M12 3.5v17M16 7.5v9M20 10.2v3.6", "", "") }
    val waveLow: ImageVector by lazy { glyph("waveLow", "M6 10.5v3M12 7.5v9M18 10.5v3", "", "") }
    val volume: ImageVector by lazy { glyph("volume", "M15.5 9a4.2 4.2 0 0 1 0 6M18.3 6.2a8.2 8.2 0 0 1 0 11.6", "M11.5 5.4v13.2a.8.8 0 0 1-1.35.58L6.6 16H4.5A1.5 1.5 0 0 1 3 14.5v-5A1.5 1.5 0 0 1 4.5 8h2.1l3.55-3.18a.8.8 0 0 1 1.35.58z", "") }
    val speakers: ImageVector by lazy { glyph("speakers", "M9.5 3h5a3.5 3.5 0 0 1 3.5 3.5v11a3.5 3.5 0 0 1 -3.5 3.5h-5a3.5 3.5 0 0 1 -3.5 -3.5v-11a3.5 3.5 0 0 1 3.5 -3.5zM9 14.3a3 3 0 1 0 6 0a3 3 0 1 0 -6 0zM12 7.2h.01", "", "") }
    /** by name (Icon) */
    fun named(name: String): ImageVector? = when (name) {
        "close" -> close
        "check" -> check
        "plus" -> plus
        "minus" -> minus
        "chevronDown" -> chevronDown
        "chevronUp" -> chevronUp
        "chevronRight" -> chevronRight
        "back" -> back
        "arrowDown" -> arrowDown
        "unfold" -> unfold
        "sort" -> sort
        "slide" -> slide
        "undo" -> undo
        "refresh" -> refresh
        "replay" -> replay
        "expand" -> expand
        "rotate" -> rotate
        "search" -> search
        "more" -> more
        "moreV" -> moreV
        "sliders" -> sliders
        "list" -> list
        "share" -> share
        "signOut" -> signOut
        "home" -> home
        "homeLine" -> homeLine
        "libraries" -> libraries
        "settings" -> settings
        "checkCircle" -> checkCircle
        "checkCircleFill" -> checkCircleFill
        "xCircle" -> xCircle
        "xCircleFill" -> xCircleFill
        "plusCircleFill" -> plusCircleFill
        "minusCircle" -> minusCircle
        "stopCircle" -> stopCircle
        "info" -> info
        "playCircle" -> playCircle
        "block" -> block
        "clock" -> clock
        "warning" -> warning
        "hourglass" -> hourglass
        "wifiOff" -> wifiOff
        "heart" -> heart
        "heartLine" -> heartLine
        "heartOff" -> heartOff
        "thumbDown" -> thumbDown
        "bell" -> bell
        "bellLine" -> bellLine
        "bellOff" -> bellOff
        "bookmark" -> bookmark
        "bookmarkLine" -> bookmarkLine
        "sparkles" -> sparkles
        "download" -> download
        "downloadCircle" -> downloadCircle
        "downloadCircleFill" -> downloadCircleFill
        "downloaded" -> downloaded
        "cloud" -> cloud
        "cloudAdd" -> cloudAdd
        "cloudDown" -> cloudDown
        "server" -> server
        "storage" -> storage
        "person" -> person
        "people" -> people
        "lock" -> lock
        "unlock" -> unlock
        "eye" -> eye
        "eyeOff" -> eyeOff
        "edit" -> edit
        "trash" -> trash
        "touch" -> touch
        "phone" -> phone
        "calendar" -> calendar
        "doc" -> doc
        "speed" -> speed
        "sun" -> sun
        "sunLow" -> sunLow
        "textSize" -> textSize
        "textUp" -> textUp
        "textDown" -> textDown
        "film" -> film
        "tv" -> tv
        "shows" -> shows
        "liveTv" -> liveTv
        "video" -> video
        "episodes" -> episodes
        "similar" -> similar
        "subtitles" -> subtitles
        "subtitlesFill" -> subtitlesFill
        "pip" -> pip
        "quality" -> quality
        "cast" -> cast
        "castOn" -> castOn
        "photo" -> photo
        "photos" -> photos
        "folder" -> folder
        "book" -> book
        "play" -> play
        "pause" -> pause
        "stop" -> stop
        "skipPrev" -> skipPrev
        "skipNext" -> skipNext
        "forward" -> forward
        "shuffle" -> shuffle
        "repeat" -> repeat
        "repeatOne" -> repeatOne
        "music" -> music
        "musicVideo" -> musicVideo
        "album" -> album
        "playlist" -> playlist
        "queueAdd" -> queueAdd
        "playNext" -> playNext
        "clear" -> clear
        "lyrics" -> lyrics
        "mix" -> mix
        "radio" -> radio
        "wave" -> wave
        "waveLow" -> waveLow
        "volume" -> volume
        "speakers" -> speakers
        else -> null
    }
}
