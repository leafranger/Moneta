package it.finanze.app.domain

/**
 * Icona di una categoria, ricavata dall'id di ezBookkeeping (icone Line Awesome, vedi
 * docs/superpowers/specs/ezb-category-icons.md). La mappa verso l'immagine sta nella UI.
 */
enum class IconKey2 {
    FOOD, FAST_FOOD, COFFEE, COCKTAIL, BEER, WINE, SWEETS, FRUIT,
    CLOTHING, JEWELRY, BEAUTY, HOME, STORE, FURNITURE, HOUSEHOLD, UTILITIES,
    CAMERA, TOOLS, WATER, FIRE, INVOICE, BUS, CAR, FUEL,
    CHARGING, BIKE_MOTO, TRAIN, SHIP, PLANE, PHONE, COMPUTER, WIFI,
    TV, MAIL, SHIPPING, HEART, GYM_SPORT, BALL_SPORT, MUSIC, FILM,
    GAME, DICE, PETS, BEACH, TRAVEL, BOOK, EDUCATION, GIFT,
    CAKE, HEALTH, MEDICINE, GLASSES, BANK, COINS, RECEIPT, CREDIT_CARD,
    PIGGY_BANK, WORK, WALLET, TROPHY, CHART, EXCHANGE, STAR, SHOPPING_BAG,
    SHOPPING_CART, CASH, ONLINE_SHOP, APP, SERVICE, SUBSCRIPTION, REFUND, OTHER,
}

object EzbIcons {

    // Id di ezBookkeeping per ogni icona. I marchi (6000–9999) vanno su negozio online, app,
    // giochi, musica/film, spedizioni o servizi.
    private val gruppi: List<Pair<IconKey2, String>> = listOf(
        IconKey2.FOOD to "1 2",
        IconKey2.FAST_FOOD to "10 11 12 13",
        IconKey2.COFFEE to "30 31",
        IconKey2.COCKTAIL to "32 43 44",
        IconKey2.BEER to "40",
        IconKey2.WINE to "41 42",
        IconKey2.SWEETS to "70 71 72",
        IconKey2.FRUIT to "60 61 1100",
        IconKey2.CLOTHING to "100 110 130 140 150",
        IconKey2.JEWELRY to "170 171",
        IconKey2.BEAUTY to "180 190",
        IconKey2.HOME to "200 211 212",
        IconKey2.STORE to "201 202",
        IconKey2.FURNITURE to "220 221 222 223 224",
        IconKey2.HOUSEHOLD to "210 260",
        IconKey2.UTILITIES to "230 231 232",
        IconKey2.CAMERA to "240",
        IconKey2.TOOLS to "250 251 252 253",
        IconKey2.WATER to "270",
        IconKey2.FIRE to "271",
        IconKey2.INVOICE to "290 950 960",
        IconKey2.BUS to "300 310 311",
        IconKey2.CAR to "320 330 331 332 333",
        IconKey2.FUEL to "341 342",
        IconKey2.CHARGING to "340 343",
        IconKey2.BIKE_MOTO to "350 351",
        IconKey2.TRAIN to "370",
        IconKey2.SHIP to "380",
        IconKey2.PLANE to "390 391",
        IconKey2.PHONE to "400 410 420 421",
        IconKey2.COMPUTER to "241 430 431 1020 1021 1022 1023 1024 1025 1026",
        IconKey2.WIFI to "440 441 442 443 1027",
        IconKey2.TV to "450 451",
        IconKey2.MAIL to "460",
        IconKey2.SHIPPING to "470 471 480 592 6500 6501 6502 6503",
        IconKey2.HEART to "500 780",
        IconKey2.GYM_SPORT to "510 511 512 513 514 515 516 517 518 519",
        IconKey2.BALL_SPORT to "520 521 522 523 524 530 531 532",
        IconKey2.MUSIC to "540 541 542 551 553 554 571 7300 7301",
        IconKey2.FILM to "550 552 7200",
        IconKey2.GAME to "555 560 562 7000 7001 7100",
        IconKey2.DICE to "563 564 565",
        IconKey2.PETS to "580 581 582 583 589",
        IconKey2.BEACH to "590 591 593",
        IconKey2.TRAVEL to "594 595 596 597 599 6410",
        IconKey2.BOOK to "600 610 611 620",
        IconKey2.EDUCATION to "490 640 660",
        IconKey2.GIFT to "700 710 711 760",
        IconKey2.CAKE to "720",
        IconKey2.HEALTH to "800 810 811 820 821 840 870 881 890 891 892 893",
        IconKey2.MEDICINE to "850 860 861 862 863",
        IconKey2.GLASSES to "880",
        IconKey2.BANK to "900 990",
        IconKey2.COINS to "910 930 3010",
        IconKey2.RECEIPT to "920 5030",
        IconKey2.CREDIT_CARD to "980",
        IconKey2.PIGGY_BANK to "981",
        IconKey2.WORK to "2000 2080",
        IconKey2.WALLET to "2010",
        IconKey2.TROPHY to "680 2020 2021",
        IconKey2.CHART to "970 2100 2101",
        IconKey2.EXCHANGE to "3100 4000 4900",
        IconKey2.STAR to "5000 5010",
        IconKey2.SHOPPING_BAG to "5100",
        IconKey2.SHOPPING_CART to "5101 5102",
        IconKey2.CASH to "5200",
        IconKey2.ONLINE_SHOP to "6000 6001 6300",
        IconKey2.APP to "6010 6100 6101 6200 8000 8100 9100 9101",
        IconKey2.SERVICE to "6400 9000 9001 9002",
        IconKey2.OTHER to "561 570 1000 1010 5020 5040 5050",
    )

    private val perId: Map<String, IconKey2> =
        gruppi.flatMap { (icona, ids) -> ids.split(' ').map { it to icona } }.toMap()

    /** Gli id di ezBookkeeping che hanno un'icona propria. */
    val mappedIds: Set<String> get() = perId.keys

    /** Icona dall'id di ezBookkeeping; se l'id manca o è sconosciuto, dal nome della categoria. */
    fun key(iconId: String, categoryName: String): IconKey2 =
        perId[iconId.trim()] ?: iconFor(categoryName).toKey2()

    private val esadecimale = Regex("[0-9a-fA-F]{6}")

    /**
     * Colore ARGB opaco da un esadecimale `RRGGBB` senza #; null se non è valido o se è
     * `000000`, il valore predefinito di ezBookkeeping per "colore non scelto".
     */
    fun color(hex: String): Long? {
        val pulito = hex.trim()
        if (!pulito.matches(esadecimale) || pulito == "000000") return null
        return 0xFF000000L or pulito.toLong(16)
    }

    private fun IconKey.toKey2(): IconKey2 = when (this) {
        IconKey.CAFE -> IconKey2.COFFEE
        IconKey.BAR -> IconKey2.COCKTAIL
        IconKey.RESTAURANT -> IconKey2.FOOD
        IconKey.GROCERY -> IconKey2.SHOPPING_CART
        IconKey.FUEL -> IconKey2.FUEL
        IconKey.GAME -> IconKey2.DICE
        IconKey.TRANSPORT -> IconKey2.BUS
        IconKey.SUBSCRIPTION -> IconKey2.SUBSCRIPTION
        IconKey.SALARY -> IconKey2.CASH
        IconKey.REFUND -> IconKey2.REFUND
        IconKey.GIFT -> IconKey2.GIFT
        IconKey.TRANSFER -> IconKey2.EXCHANGE
        IconKey.CASH -> IconKey2.CASH
        IconKey.OTHER -> IconKey2.OTHER
    }
}
