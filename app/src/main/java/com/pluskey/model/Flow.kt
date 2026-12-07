package com.pluskey.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** What happens when a flow is started while it's still running. */
enum class Concurrency(val label: String) {
    RESTART("Restart it"), IGNORE("Ignore the new start"), PARALLEL("Run another copy"),
}

/**
 * An automation: any trigger starts it, it continues only if every "only if" condition holds,
 * then runs its steps top to bottom.
 */
@Serializable
data class Flow(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val triggers: List<Block> = emptyList(),
    val conditions: List<Block> = emptyList(),
    val steps: List<Block> = emptyList(),
    val concurrency: Concurrency = Concurrency.RESTART,
    /** Group name on the Flows page ("" = none). */
    val folder: String = "",
    /** Vibration when it starts; null = the default from Settings. */
    val haptic: HapticStyle? = null,
    /** Quick Settings slot 0..7 (shared with toggles), or -1. */
    val tileSlot: Int = -1,
)

/**
 * One block: a trigger, condition or action. [type] is a block id from the registry, so new
 * block types never break saved flows. Containers (If, Repeat, …) hold [then] / [otherwise],
 * and blocks that test something hold their conditions in [cond].
 */
@Serializable
data class Block(
    val id: String = UUID.randomUUID().toString(),
    val type: String,
    val p: Map<String, String> = emptyMap(),
    val cond: List<Block> = emptyList(),
    val then: List<Block> = emptyList(),
    val otherwise: List<Block> = emptyList(),
    val on: Boolean = true,
) {
    operator fun get(key: String) = p[key]
    fun with(key: String, v: String) = copy(p = p + (key to v))
    /** Deep copy with fresh ids (for duplicating). */
    fun fresh(): Block = copy(
        id = UUID.randomUUID().toString(),
        cond = cond.map { it.fresh() }, then = then.map { it.fresh() }, otherwise = otherwise.map { it.fresh() },
    )
}

// ---------- tree edits (immutable) ----------

/** Applies [op] to whichever list (at any depth) holds block [id]; [op] gets that list and the index. */
fun List<Block>.editAt(id: String, op: (List<Block>, Int) -> List<Block>): List<Block> {
    val i = indexOfFirst { it.id == id }
    if (i >= 0) return op(this, i)
    return map { b ->
        if (b.cond.isEmpty() && b.then.isEmpty() && b.otherwise.isEmpty()) b
        else b.copy(cond = b.cond.editAt(id, op), then = b.then.editAt(id, op), otherwise = b.otherwise.editAt(id, op))
    }
}

fun List<Block>.replace(id: String, f: (Block) -> Block) = editAt(id) { l, i -> l.toMutableList().also { it[i] = f(it[i]) } }
fun List<Block>.remove(id: String) = editAt(id) { l, i -> l.toMutableList().also { it.removeAt(i) } }
fun List<Block>.duplicate(id: String) = editAt(id) { l, i -> l.toMutableList().also { it.add(i + 1, it[i].fresh()) } }
fun List<Block>.move(id: String, by: Int) = editAt(id) { l, i ->
    val j = i + by
    if (j !in l.indices) l else l.toMutableList().also { val b = it.removeAt(i); it.add(j, b) }
}

enum class Slot { TRIGGERS, CONDITIONS, STEPS, COND, THEN, ELSE }

/** Applies a list edit to every top-level list of the flow (ids are unique, so only one changes). */
fun Flow.edit(f: (List<Block>) -> List<Block>) = copy(triggers = f(triggers), conditions = f(conditions), steps = f(steps))

fun Flow.add(parent: String?, slot: Slot, b: Block): Flow = when (slot) {
    Slot.TRIGGERS -> copy(triggers = triggers + b)
    Slot.CONDITIONS -> copy(conditions = conditions + b)
    Slot.STEPS -> copy(steps = steps + b)
    else -> edit { list ->
        list.replace(parent ?: return@edit list) { p ->
            when (slot) {
                Slot.COND -> p.copy(cond = p.cond + b)
                Slot.THEN -> p.copy(then = p.then + b)
                else -> p.copy(otherwise = p.otherwise + b)
            }
        }
    }
}

fun List<Block>.allBlocks(): Sequence<Block> = asSequence().flatMap { sequenceOf(it) + it.cond.allBlocks() + it.then.allBlocks() + it.otherwise.allBlocks() }
