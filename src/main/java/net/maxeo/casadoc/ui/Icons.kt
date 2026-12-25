package net.maxeo.casadoc.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Icone a tratto. */
object Icons {
    internal fun stroke(name: String, path: String, width: Float = 1.9f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    internal fun solid(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

    val Back = stroke("Back", "M20 12H4m7-7-7 7 7 7")
    val Close = stroke("Close", "M6 6l12 12M6 18 18 6")
    val Add = stroke("Add", "M12 5v14M5 12h14", 2.2f)
    val Search = stroke("Search", "M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Zm-2 5 6 6")
    val Edit = stroke("Edit", "m4 15 12-12q1-1 2 0l3 3q1 1 0 2L9 20l-6 1zM14 5l5 5")
    val Settings = stroke("Settings", "M10.36 5.30L10.58 2.91L13.42 2.91L13.64 5.30L15.58 6.10L17.42 4.57L19.43 6.58L17.90 8.42L18.70 10.36L21.09 10.58L21.09 13.42L18.70 13.64" +
        "L17.90 15.58L19.43 17.42L17.42 19.43L15.58 17.90L13.64 18.70L13.42 21.09L10.58 21.09L10.36 18.70L8.42 17.90L6.58 19.43L4.57 17.42L6.10 15.58" +
        "L5.30 13.64L2.91 13.42L2.91 10.58L5.30 10.36L6.10 8.42L4.57 6.58L6.58 4.57L8.42 6.10zM15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0", 1.7f)
    val Coffee = stroke("Coffee", "M5 10h11v5a5 5 0 0 1-5 5H10a5 5 0 0 1-5-5zM16 11h1.500a2.500 2.500 0 0 1 0 5H16M8 3v3M13 3v3")
    val Store = stroke("Store", "M5 8h14l1 12H4zM8.500 11V7a3.500 3.500 0 0 1 7 0v4")
    val Check = stroke("Check", "m5 12 5 5L19 7", 2.6f)
    val Done = stroke("Done", "m4 12 5 5L20 6")
    val Up = stroke("Up", "m6 15 6-6 6 6")
    val Down = stroke("Down", "m6 9 6 6 6-6")
    val Minus = stroke("Minus", "M5 12h14")
    val Left = stroke("Left", "m15 6-6 6 6 6")
    val Sign = stroke("Sign", "M3 17q4-11 6.500-11t-1.500 7q-1.500 4 1 3.500t4-4q-.5 4 1.500 4t3-3M3 21h18")
    val Grid = stroke("Grid", "M4 4h6v7H4zM14 4h6v7h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    val Marker = stroke("Marker", "m9 12 7-9 5 4-7 9-5 1zM9 12l-1 4M3 21h18")
    val Letter = stroke("Letter", "M5 7V4h14v3M12 4v16M9 20h6")
    val Rotate = stroke("Rotate", "M20 4v5h-5M20 9a8.500 8.500 0 1 0 .5 5")
    val Print = stroke("Print", "M7 9V3h10v6M7 17H5q-2 0-2-2v-4q0-2 2-2h14q2 0 2 2v4q0 2-2 2h-2M7 14h10v7H7z")
    val Info = stroke("Info", "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 11v5M12 8v.1")
    val Copy = stroke("Copy", "M9 8h9q1 0 1 1v11q0 1-1 1H9q-1 0-1-1V9q0-1 1-1zM5 16V4q0-1 1-1h9")
    val Right = stroke("Right", "m9 6 6 6-6 6")
    val PreviousPage = stroke("PreviousPage", "m12 6-6 6 6 6M18 6l-6 6 6 6")
    val NextPage = stroke("NextPage", "m12 6 6 6-6 6M6 6l6 6-6 6")
    val Timer = stroke("Timer", "M20 14.500A8.500 8.500 0 1 1 9.500 4a7 7 0 0 0 10.500 10.500Z")
    val More = solid("More", "M12 4.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6M12 10.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6M12 16.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6")
    val Share = stroke("Share", "M21 5a3 3 0 1 1-6 0 3 3 0 1 1 6 0M9 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0M21 19a3 3 0 1 1-6 0 3 3 0 1 1 6 0M8.6 13.5l6.8 4M15.4 6.5l-6.8 4")
    val Save = stroke("Save", "M4 15v4q0 2 2 2h12q2 0 2-2v-4M12 3v13m-6-6 6 6 6-6")
    val Open = stroke("Open", "M4 19V6q0-2 2-2h4l2 3h7q2 0 2 2v1M4 19l3-8q.4-1 1.500-1H21q1.500 0 1 1.500l-2.300 6.500q-.5 1.500-2 1.500H5q-1 0-1-.5")
    val Document = stroke("Document", "M6 4q0-2 2-2h8l5 5v13q0 2-2 2H8q-2 0-2-2zM15 2v6h6M9.5 12h7M9.5 15.5h7M9.5 19h4")
    val File = stroke("File", "M6 4q0-2 2-2h8l5 5v13q0 2-2 2H8q-2 0-2-2zM15 2v6h6")
    val Visit = stroke("Visit", "M11 2v2M5 2v2M5 3H4q-2 0-2 2v4a6 6 0 0 0 12 0V5q0-2-2-2h-1M8 15a6 6 0 0 0 12 0v-3M22 10a2 2 0 1 1-4 0 2 2 0 1 1 4 0")
    val Summary = stroke("Summary", "M6 3h12q2 0 2 2v14q0 2-2 2H6q-2 0-2-2V5q0-2 2-2zM8 8h8m-8 4h8m-8 4h5")
    val Notes = stroke("Notes", "M5 3h14v14l-4 4H5zM15 21v-4h4M8 8h8m-8 4h6")
    val Todo = stroke("Todo", "m3 6 2 2 3-4m3 2h10M3 13l2 2 3-4m3 2h10M3 20h4m4 0h10")
    val Pill = stroke("Pill", "M4 12 12 4a5.65 5.65 0 0 1 8 8l-8 8a5.65 5.65 0 0 1-8-8Zm4-4 8 8")
    val Syringe = stroke("Syringe", "m18 2 4 4m-5 1 3-3m-1 5L8.7 19.3q-1.7 1.700-3.400 0l-.6-.6q-1.700-1.700 0-3.400L15 5m-6 6 4 4m-8 4-3 3m12-18 6 6")
    val Tool = stroke("Tool", "M14.700 6.300a1 1 0 0 0 0 1.400l1.600 1.600a1 1 0 0 0 1.400 0l3.800-3.800a6 6 0 0 1-7.900 7.900l-6.900 6.900a2.100 2.100 0 0 1-3-3l6.900-6.900a6 6 0 0 1 7.900-7.900z")
    val Person = stroke("Person", "M16 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4 21q0-7 8-7t8 7")
    val Wave = stroke("Wave", "M3 10v4m4-8v12m5-15v18m5-14v10m4-7v4")
    val Mic = stroke("Mic", "M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3M5 11a7 7 0 0 0 14 0M12 18v3")
    val Photo = stroke("Photo", "M4 6h4l2-3h4l2 3h4q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V8q0-2 2-2M16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0")
    val Gallery = stroke("Gallery", "M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2zM3 16l5-5 5 5 3-3 5 5M16.500 8.500h.1")
    val Clip = stroke("Clip", "M20 11 12 19a5 5 0 0 1-7-7l8-8a3.500 3.500 0 0 1 5 5l-8 8a2 2 0 0 1-3-3l7-7")
    val Trash = stroke("Trash", "M4 7h16M10 11v6m4-6v6M6 7l1 13h10l1-13M9 7V4h6v3")
    val Lock = stroke("Lock", "M6 11h12q1 0 1 1v8q0 1-1 1H6q-1 0-1-1v-8q0-1 1-1zM8 11V7a4 4 0 0 1 8 0v4")
    val Warning = stroke("Warning", "M12 4 2.500 20h19zM12 10v4.500M12 17.300v.1")
    val Play = solid("Play", "M8 4.500q0-1.300 1.200-.7l11 7q1.200.8 0 1.600l-11 7q-1.200.7-1.200-.7z")
    val Pause = solid("Pause", "M7 4h2q1 0 1 1v14q0 1-1 1H7q-1 0-1-1V5q0-1 1-1zM15 4h2q1 0 1 1v14q0 1-1 1h-2q-1 0-1-1V5q0-1 1-1z")
    val Stop = solid("Stop", "M7.500 6h9q1.500 0 1.500 1.500v9q0 1.500-1.500 1.500h-9q-1.500 0-1.500-1.500v-9q0-1.500 1.500-1.500z")
    val Heading = stroke("Heading", "M6 5v14M18 5v14M6 12h12", 2.2f)
    val Bold = stroke("Bold", "M7 5h6a3.500 3.500 0 0 1 0 7H7zM7 12h7a3.500 3.500 0 0 1 0 7H7z", 2.4f)
    val Italic = stroke("Italic", "M11 5h7M6 19h7M14.500 5l-5 14", 2f)
    val List = stroke("List", "M9 6h11M9 12h11M9 18h11M4 6h.1M4 12h.1M4 18h.1", 2.2f)
    val Numbered = stroke("Numbered", "M10 6h10M10 12h10M10 18h10M3.500 4.500 5 3.500v5M3.500 15q1.300-1.500 2.300-.5t-2.300 4h2.700", 1.9f)
    val Link = stroke("Link", "M10 14a4 4 0 0 0 6 .5l3-3a4 4 0 0 0-5.700-5.700l-1.500 1.500M14 10a4 4 0 0 0-6-.5l-3 3a4 4 0 0 0 5.700 5.700l1.500-1.500", 2f)
    val Code = stroke("Code", "m8 7-5 5 5 5M16 7l5 5-5 5M14 4l-4 16", 2f)
    val Wrap = stroke("Wrap", "M4 6h16M4 12h13a3 3 0 0 1 0 6h-5m2.500-2.500L12 18l2.500 2.500M4 18h4", 2f)
    val Quote = stroke("Quote", "M4 5v14M9 7h11M9 12h11M9 17h7", 2f)
    val Undo = stroke("Undo", "M8 5 4 9l4 4M4 9h10a6 6 0 0 1 0 12h-3")
    val Redo = stroke("Redo", "m16 5 4 4-4 4M20 9H10a6 6 0 0 0 0 12h3")

    val Phone = stroke("Phone", "M8 2h8q2 0 2 2v16q0 2-2 2H8q-2 0-2-2V4q0-2 2-2zM11 18.500h2")
    val NewFolder = stroke("NewFolder", "M3 7q0-2 2-2h4l2.500 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2zM12 11v6M9 14h6")
    val Folder = stroke("Folder", "M3 7q0-2 2-2h4l2.500 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2z")
    val Card = stroke("Card", "M7 3h8l4 4v12q0 2-2 2H7q-2 0-2-2V5q0-2 2-2zM9 6.500v3M12 6.500v3M15 8v1.500")
    val Film = stroke("Film", "M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2zM10 8.500v7l5.500-3.500z")
    val Music = stroke("Music", "M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0V5l12-2v13M21 16a3 3 0 1 1-6 0 3 3 0 1 1 6 0")
    val Chat = stroke("Chat", "M4 20l1.300-4A8.500 8.500 0 1 1 8.500 19zM8.500 10h7M8.500 13.500h4.500")
    val Archive = stroke("Archive", "M4 4h16v5H4zM5.500 9v9q0 2 2 2h9q2 0 2-2V9M10 13h4")
    val App = stroke("App", "M12 2.500 20.500 7v10L12 21.500 3.500 17V7zM3.500 7 12 11.500 20.500 7M12 11.500v10")
    val Clock = stroke("Clock", "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5.500l3.500 2")
    val Star = stroke("Star", "m12 3 2.800 5.800 6.200.9-4.500 4.400 1.100 6.300-5.600-3-5.600 3 1.100-6.300L3 9.700l6.200-.9z")
    val Sort = stroke("Sort", "M7 5v14m-3.500-3.500L7 19l3.500-3.500M13 6h8M13 12h6M13 18h4")
    val Move = stroke("Move", "M3 7q0-2 2-2h4l2.500 3H19q2 0 2 2v8q0 2-2 2H5q-2 0-2-2zM8 14h7.500m-3-3 3 3-3 3")
    val Weight = stroke("Weight", "M4 20V10M10 20V4M16 20v-8M21 20H3")
    val Power = stroke("Power", "M12 3v9M7 6.5a8 8 0 1 0 10 0")
    val Eye = stroke("Eye", "M2 12q4-7 10-7t10 7q-4 7-10 7T2 12zM15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0")
    val Restore = stroke("Restore", "M4 4v5h5M4 9a8.500 8.500 0 1 1-.5 5M12 8v4.500l3 2")

    /** La freccia tonda del salto di 15 secondi (il numero lo scrive chi la usa). */
    val Skip = ImageVector.Builder("Skip", 28.dp, 28.dp, 28f, 28f)
        .addPath(addPathNodes("M21 6.500A10.500 10.500 0 1 0 24.500 13M21.300 1.800v5.200h-5.200"), stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}
