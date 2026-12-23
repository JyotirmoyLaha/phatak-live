package com.phataklive

import com.phataklive.data.PhatakDb
import com.phataklive.data.Row
import com.phataklive.data.Sql
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** The app's own database file and SQL, run through JDBC. */
object RailDb {
    private val conn: Connection by lazy { DriverManager.getConnection("jdbc:sqlite:src/main/assets/phatak.db") }

    private val sql = object : Sql {
        override fun <T : Any> query(sql: String, vararg args: String, row: (Row) -> T?): List<T> = synchronized(conn) {
            conn.prepareStatement(sql).use { st ->
                args.forEachIndexed { i, a -> st.setString(i + 1, a) }
                st.executeQuery().use { rs ->
                    val r = JdbcRow(rs)
                    buildList { while (rs.next()) row(r)?.let { add(it) } }
                }
            }
        }
    }

    private class JdbcRow(private val rs: ResultSet) : Row {
        override fun str(i: Int): String = rs.getString(i + 1)
        override fun int(i: Int) = rs.getInt(i + 1)
        override fun dbl(i: Int) = rs.getDouble(i + 1)
        override fun isNull(i: Int): Boolean { rs.getObject(i + 1); return rs.wasNull() }
    }

    val db = PhatakDb(sql)
}
