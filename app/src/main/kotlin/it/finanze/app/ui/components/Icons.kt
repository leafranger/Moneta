package it.finanze.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.LocalAtm
import androidx.compose.material.icons.rounded.LocalBar
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.ui.graphics.vector.ImageVector
import it.finanze.app.domain.IconKey

/** Immagine (Material Symbols Rounded) della chiave d'icona scelta dal dominio. */
fun IconKey.vector(): ImageVector = when (this) {
    IconKey.CAFE -> Icons.Rounded.LocalCafe
    IconKey.BAR -> Icons.Rounded.LocalBar
    IconKey.RESTAURANT -> Icons.Rounded.Restaurant
    IconKey.GROCERY -> Icons.Rounded.ShoppingCart
    IconKey.FUEL -> Icons.Rounded.LocalGasStation
    IconKey.GAME -> Icons.Rounded.Casino
    IconKey.TRANSPORT -> Icons.Rounded.DirectionsBus
    IconKey.SUBSCRIPTION -> Icons.Rounded.Subscriptions
    IconKey.SALARY -> Icons.Rounded.Payments
    IconKey.REFUND -> Icons.Rounded.Replay
    IconKey.GIFT -> Icons.Rounded.Redeem
    IconKey.TRANSFER -> Icons.Rounded.SwapHoriz
    IconKey.CASH -> Icons.Rounded.LocalAtm
    IconKey.OTHER -> Icons.Rounded.Category
}
