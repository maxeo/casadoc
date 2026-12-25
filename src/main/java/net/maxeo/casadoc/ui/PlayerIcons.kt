package net.maxeo.casadoc.ui

import net.maxeo.casadoc.ui.Icons.solid
import net.maxeo.casadoc.ui.Icons.stroke

/** Le icone dei lettori video e audio, nello stesso tratto di [Icons]. */
object PlayerIcons {
    val Subtitles = stroke("Subtitles", "M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM7 12h3m3 0h4M7 15.500h6m3 0h1")
    val Fill = stroke("Fill", "M4 5h16v14H4zM8 12h8M8 12l2-2m-2 2 2 2M16 12l-2-2m2 2-2 2")
    val Fit = stroke("Fit", "M4 5h16v14H4zM7 12h3.500M17 12h-3.500M10.500 12l-2-2m2 2-2 2M13.500 12l2-2m-2 2 2 2")
    val Expand = stroke("Expand", "M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5")
    val Shrink = stroke("Shrink", "M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5")
    val Tune = stroke("Tune", "M4 7h9m4 0h3M4 17h3m4 0h9M17 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M11 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0")
    val Repeat = stroke("Repeat", "M17 3l3 3-3 3M20 6H8q-4 0-4 4v1M7 21l-3-3 3-3M4 18h12q4 0 4-4v-1")
    val RepeatOne = stroke("RepeatOne", "M17 3l3 3-3 3M20 6H8q-4 0-4 4v1M7 21l-3-3 3-3M4 18h12q4 0 4-4v-1M11 10.500l1.300-1v5")
    val Small = stroke("Small", "M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM12.500 12h5v3.500h-5z")
    val Brightness = stroke("Brightness", "M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 2.500v2M12 19.500v2M2.500 12h2M19.500 12h2M5.300 5.300l1.400 1.400M17.300 17.300l1.400 1.400M5.300 18.700l1.400-1.400M17.300 6.700l1.400-1.400")
    val Volume = stroke("Volume", "M4 9.500h3.500L12 5.500v13l-4.500-4H4zM15.500 9a4.200 4.200 0 0 1 0 6M18 6.500a7.800 7.800 0 0 1 0 11")
    val Queue = stroke("Queue", "M4 6h12M4 11h12M4 16h7M15 15.500l5.500 3-5.500 3z")
    val Timer = stroke("Timer", "M20 14.500A8.500 8.500 0 0 1 9.500 4a8.500 8.500 0 1 0 10.500 10.500z")
    val Next = solid("Next", "M5 5.200q0-1.200 1-.5l9.500 6.500q1 .8 0 1.600L6 19.300q-1 .7-1-.5zM17.500 4.500h1.500q.500 0 .5.500v14q0 .5-.5.500h-1.500z")
    val Previous = solid("Previous", "M19 5.200q0-1.200-1-.5l-9.500 6.500q-1 .8 0 1.600l9.500 6.500q1 .7 1-.5zM6.500 4.500H5q-.5 0-.5.500v14q0 .5.5.500h1.500z")
}
