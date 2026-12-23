package com.phataklive.data

/** One result row, read by column index. */
interface Row {
    fun str(i: Int): String
    fun int(i: Int): Int
    fun dbl(i: Int): Double
    fun isNull(i: Int): Boolean
}

/** Read-only queries on phatak.db: Android's SQLite in the app, plain JDBC in unit tests (same SQL, same data). */
interface Sql {
    fun <T : Any> query(sql: String, vararg args: String, row: (Row) -> T?): List<T>
}
