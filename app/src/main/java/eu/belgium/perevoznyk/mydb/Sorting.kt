package eu.belgium.perevoznyk.mydb

import java.text.Collator

/** How the record list of a table is sorted. fieldId = null sorts by the date the record was added. */
data class SortOrder(val fieldId: Long?, val ascending: Boolean) {
    fun encode() = "${fieldId ?: "added"}:${if (ascending) "asc" else "desc"}"
}

/** The default "added:desc" means newest first. */
fun parseSort(s: String): SortOrder {
    val p = s.split(":")
    return SortOrder(p.getOrNull(0)?.toLongOrNull(), p.getOrNull(1) == "asc")
}

/** Fields that cannot be sorted (they hold file names). */
val NOT_SORTABLE = setOf(FieldType.IMAGE, FieldType.PHOTOS, FieldType.DOCUMENTS)

private val NUMERIC = setOf(FieldType.NUMBER, FieldType.PRICE, FieldType.RATING)
private val PLAIN_ORDER = setOf(FieldType.DATE, FieldType.REMINDER, FieldType.TIME) // ISO text sorts correctly as it is

/** Names of the two directions, depending on what is sorted. */
fun sortDirectionLabels(f: Fld?): Pair<String, String> = when (f?.type) {
    null -> "Oldest first" to "Newest first"
    FieldType.NUMBER, FieldType.PRICE, FieldType.RATING -> "Lowest first" to "Highest first"
    FieldType.DATE, FieldType.REMINDER -> "Oldest first" to "Newest first"
    FieldType.TIME -> "Earliest first" to "Latest first"
    FieldType.BOOLEAN -> "Unchecked first" to "Checked first"
    else -> "A → Z" to "Z → A"
}

fun describeSort(order: SortOrder, fields: List<Fld>): String {
    val f = fields.firstOrNull { it.id == order.fieldId }
    val (asc, desc) = sortDirectionLabels(f)
    return "${f?.name ?: "Date added"} · ${if (order.ascending) asc else desc}"
}

/**
 * Sorts records. [recs] come newest first (that is the "Date added, newest first" order). Records without a
 * value are always listed last; records with equal values keep the newest-first order.
 */
fun sortRecords(recs: List<Rec>, fields: List<Fld>, order: SortOrder): List<Rec> {
    val fid = order.fieldId ?: return if (order.ascending) recs.asReversed() else recs
    val f = fields.firstOrNull { it.id == fid } ?: return recs
    fun value(r: Rec) = r.values[fid].orEmpty()
    fun directed(cmp: Comparator<Rec>) = if (order.ascending) cmp else cmp.reversed()

    return when {
        f.type == FieldType.BOOLEAN ->
            recs.sortedWith(directed(compareBy { if (value(it) == "true") 1 else 0 }))

        f.type in NUMERIC -> {
            fun number(r: Rec) = value(r).replace(',', '.').toDoubleOrNull()
            val (with, without) = recs.partition { number(it) != null }
            with.sortedWith(directed(compareBy { number(it)!! })) + without
        }

        f.type in PLAIN_ORDER -> {
            val (with, without) = recs.partition { value(it).isNotBlank() }
            with.sortedWith(directed(compareBy { value(it) })) + without
        }

        else -> {
            val collator = Collator.getInstance().apply { strength = Collator.PRIMARY } // ignores case and accents
            val (with, without) = recs.partition { value(it).isNotBlank() }
            with.sortedWith(directed { a, b -> collator.compare(value(a), value(b)) }) + without
        }
    }
}
