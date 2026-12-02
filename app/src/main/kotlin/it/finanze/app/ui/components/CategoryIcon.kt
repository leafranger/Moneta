package it.finanze.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Fastfood
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Icecream
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LocalBar
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.LocalMall
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Luggage
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.RequestQuote
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.SportsBar
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.TwoWheeler
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WineBar
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.IconKey2
import it.finanze.app.ui.theme.contrastRatio

/** Colore delle categorie senza un colore valido. */
private val ColoreNeutro = Color(0xFF6B6680)

/**
 * Icona e colore della categoria come su ezBookkeeping. Una sottocategoria senza icona usa
 * quella del genitore: è il chiamante a passare il genitore.
 */
fun CategoryEntity.badge(): Pair<ImageVector, Color> =
    EzbIcons.key(icon, name).vector() to (EzbIcons.color(color)?.let { Color(it) } ?: ColoreNeutro)

/** Icona e colore di un nodo del selettore (già ereditati dalla principale); null = categoria non scelta. */
fun CategoryNode?.badge(): Pair<ImageVector, Color> =
    (this?.icon ?: IconKey2.OTHER).vector() to (this?.color?.let { Color(it) } ?: ColoreNeutro)

/** Icona quasi nera su fondo chiaro (giallo, lime), come il testo sul pieno di Entrata. */
private val IconaScura = Color(0xFF0E0F0C)

/** Colore dell'icona sul fondo [bg]: bianco o quasi nero, quello con più contrasto. */
fun badgeIconColor(bg: Color): Color =
    if (contrastRatio(Color.White, bg) >= contrastRatio(IconaScura, bg)) Color.White else IconaScura

/** Quadrato arrotondato nel colore della categoria con l'icona bianca o scura, la più leggibile. */
@Composable
fun CategoryBadge(icon: ImageVector, color: Color, size: Dp = 28.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(color, RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = badgeIconColor(color), modifier = Modifier.size(size * 0.6f))
    }
}

/** Immagine (Material Rounded) dell'icona di categoria. */
fun IconKey2.vector(): ImageVector = when (this) {
    IconKey2.FOOD -> Icons.Rounded.Restaurant
    IconKey2.FAST_FOOD -> Icons.Rounded.Fastfood
    IconKey2.COFFEE -> Icons.Rounded.LocalCafe
    IconKey2.COCKTAIL -> Icons.Rounded.LocalBar
    IconKey2.BEER -> Icons.Rounded.SportsBar
    IconKey2.WINE -> Icons.Rounded.WineBar
    IconKey2.SWEETS -> Icons.Rounded.Icecream
    IconKey2.FRUIT -> Icons.Rounded.Eco
    IconKey2.CLOTHING -> Icons.Rounded.Checkroom
    IconKey2.JEWELRY -> Icons.Rounded.Diamond
    IconKey2.BEAUTY -> Icons.Rounded.ContentCut
    IconKey2.HOME -> Icons.Rounded.Home
    IconKey2.STORE -> Icons.Rounded.Storefront
    IconKey2.FURNITURE -> Icons.Rounded.Weekend
    IconKey2.HOUSEHOLD -> Icons.Rounded.CleaningServices
    IconKey2.UTILITIES -> Icons.Rounded.Lightbulb
    IconKey2.CAMERA -> Icons.Rounded.PhotoCamera
    IconKey2.TOOLS -> Icons.Rounded.Handyman
    IconKey2.WATER -> Icons.Rounded.WaterDrop
    IconKey2.FIRE -> Icons.Rounded.LocalFireDepartment
    IconKey2.INVOICE -> Icons.Rounded.RequestQuote
    IconKey2.BUS -> Icons.Rounded.DirectionsBus
    IconKey2.CAR -> Icons.Rounded.DirectionsCar
    IconKey2.FUEL -> Icons.Rounded.LocalGasStation
    IconKey2.CHARGING -> Icons.Rounded.EvStation
    IconKey2.BIKE_MOTO -> Icons.Rounded.TwoWheeler
    IconKey2.TRAIN -> Icons.Rounded.Train
    IconKey2.SHIP -> Icons.Rounded.DirectionsBoat
    IconKey2.PLANE -> Icons.Rounded.Flight
    IconKey2.PHONE -> Icons.Rounded.PhoneIphone
    IconKey2.COMPUTER -> Icons.Rounded.Computer
    IconKey2.WIFI -> Icons.Rounded.Wifi
    IconKey2.TV -> Icons.Rounded.Tv
    IconKey2.MAIL -> Icons.Rounded.Mail
    IconKey2.SHIPPING -> Icons.Rounded.LocalShipping
    IconKey2.HEART -> Icons.Rounded.Favorite
    IconKey2.GYM_SPORT -> Icons.Rounded.FitnessCenter
    IconKey2.BALL_SPORT -> Icons.Rounded.SportsSoccer
    IconKey2.MUSIC -> Icons.Rounded.MusicNote
    IconKey2.FILM -> Icons.Rounded.Movie
    IconKey2.GAME -> Icons.Rounded.SportsEsports
    IconKey2.DICE -> Icons.Rounded.Casino
    IconKey2.PETS -> Icons.Rounded.Pets
    IconKey2.BEACH -> Icons.Rounded.BeachAccess
    IconKey2.TRAVEL -> Icons.Rounded.Luggage
    IconKey2.BOOK -> Icons.AutoMirrored.Rounded.MenuBook
    IconKey2.EDUCATION -> Icons.Rounded.School
    IconKey2.GIFT -> Icons.Rounded.CardGiftcard
    IconKey2.CAKE -> Icons.Rounded.Cake
    IconKey2.HEALTH -> Icons.Rounded.LocalHospital
    IconKey2.MEDICINE -> Icons.Rounded.Medication
    IconKey2.GLASSES -> Icons.Rounded.Visibility
    IconKey2.BANK -> Icons.Rounded.AccountBalance
    IconKey2.COINS -> Icons.Rounded.MonetizationOn
    IconKey2.RECEIPT -> Icons.AutoMirrored.Rounded.ReceiptLong
    IconKey2.CREDIT_CARD -> Icons.Rounded.CreditCard
    IconKey2.PIGGY_BANK -> Icons.Rounded.Savings
    IconKey2.WORK -> Icons.Rounded.Work
    IconKey2.WALLET -> Icons.Rounded.AccountBalanceWallet
    IconKey2.TROPHY -> Icons.Rounded.EmojiEvents
    IconKey2.CHART -> Icons.AutoMirrored.Rounded.ShowChart
    IconKey2.EXCHANGE -> Icons.Rounded.SwapHoriz
    IconKey2.STAR -> Icons.Rounded.Star
    IconKey2.SHOPPING_BAG -> Icons.Rounded.ShoppingBag
    IconKey2.SHOPPING_CART -> Icons.Rounded.ShoppingCart
    IconKey2.CASH -> Icons.Rounded.Payments
    IconKey2.ONLINE_SHOP -> Icons.Rounded.LocalMall
    IconKey2.APP -> Icons.Rounded.Apps
    IconKey2.SERVICE -> Icons.Rounded.Cloud
    IconKey2.SUBSCRIPTION -> Icons.Rounded.Subscriptions
    IconKey2.REFUND -> Icons.Rounded.Replay
    IconKey2.OTHER -> Icons.Rounded.Category
}
