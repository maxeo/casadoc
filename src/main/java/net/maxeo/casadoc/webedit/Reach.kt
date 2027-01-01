package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.web.folded
import net.maxeo.casadoc.web.namedBackup

/** Un file che si chiama [name] dal browser poi non si vedrebbe. */
internal fun unseen(name: String) = folded(name).let { it.isEmpty() || it.startsWith('.') } || namedBackup(name)
