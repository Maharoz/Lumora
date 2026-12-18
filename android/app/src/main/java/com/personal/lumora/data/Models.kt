package com.personal.lumora.data

import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class CourseState(
    val completed: MutableMap<String, Boolean> = mutableMapOf(),
    val changedAt: MutableMap<String, Long> = mutableMapOf(),
    val positions: MutableMap<String, Long> = mutableMapOf(),   // ms
    val durations: MutableMap<String, Long> = mutableMapOf(),   // ms
    var last: String? = null,
    /** Lectures changed on this phone that the PC (main database) has not received yet. */
    val dirty: MutableSet<String> = mutableSetOf(),
    /** Text courses: lessons completed and total, as last reported by the course page. */
    var textDone: Int = 0,
    var textTotal: Int = 0,
)

@Serializable
data class AppData(
    val recent: MutableList<String> = mutableListOf(),
    val courses: MutableMap<String, CourseState> = mutableMapOf(),
    var syncHost: String? = null,
    var syncName: String? = null,
    var autoplay: Boolean = true,
    var captions: Boolean = true,
    var speed: Float = 1f,
)

class Lecture(
    val id: String,          // path relative to course root, '/' separated
    val title: String,
    val file: File,
    val subtitle: File?,
) {
    var index: Int = 0
}

class Section(val title: String, val lectures: List<Lecture>)

class Course(val root: String, val title: String, val sections: List<Section>) {
    val lectures: List<Lecture> = sections.flatMap { it.lectures }
}

/** Matches the desktop app: courses are identified across devices by folder name. */
fun courseKey(root: String): String = File(root.trimEnd('/', '\\')).name.trim().lowercase()
