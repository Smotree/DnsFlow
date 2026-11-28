package ru.dnsflow.app.ui

/** Russian noun form for [n]: 1 телефон, 2 телефона, 5 телефонов (11–14 always take [many]). */
fun ruPlural(n: Int, one: String, few: String, many: String): String = when {
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}

/** "2 телефона", "5 телефонов": the team size as people read it. */
fun teamCount(n: Int): String = "$n " + ruPlural(n, "телефон", "телефона", "телефонов")

/** "3 части", "5 частей". */
fun partsCount(n: Int): String = "$n " + ruPlural(n, "часть", "части", "частей")
