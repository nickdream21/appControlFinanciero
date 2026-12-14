package app.controlfinanciero.ui.designsystem

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector
import app.controlfinanciero.data.db.AccountType

/** Íconos disponibles para categorías. La clave es lo que se guarda en la base de datos. */
object AppIcons {
    val categoryIcons: Map<String, ImageVector> = linkedMapOf(
        "restaurant" to Icons.Rounded.Restaurant,
        "cart" to Icons.Rounded.ShoppingCart,
        "car" to Icons.Rounded.DirectionsCar,
        "home" to Icons.Rounded.Home,
        "bolt" to Icons.Rounded.Bolt,
        "health" to Icons.Rounded.LocalHospital,
        "school" to Icons.Rounded.School,
        "movie" to Icons.Rounded.Movie,
        "bag" to Icons.Rounded.ShoppingBag,
        "repeat" to Icons.Rounded.Repeat,
        "family" to Icons.Rounded.FamilyRestroom,
        "pets" to Icons.Rounded.Pets,
        "coffee" to Icons.Rounded.LocalCafe,
        "fuel" to Icons.Rounded.LocalGasStation,
        "flight" to Icons.Rounded.Flight,
        "fitness" to Icons.Rounded.FitnessCenter,
        "phone" to Icons.Rounded.PhoneIphone,
        "wifi" to Icons.Rounded.Wifi,
        "clothes" to Icons.Rounded.Checkroom,
        "gift" to Icons.Rounded.Redeem,
        "build" to Icons.Rounded.Build,
        "work" to Icons.Rounded.Work,
        "store" to Icons.Rounded.Store,
        "swap" to Icons.Rounded.SwapHoriz,
        "savings" to Icons.Rounded.Savings,
        "more" to Icons.Rounded.MoreHoriz,
    )

    fun category(key: String?): ImageVector = categoryIcons[key] ?: Icons.Rounded.MoreHoriz

    fun account(type: AccountType): ImageVector = when (type) {
        AccountType.CASH -> Icons.Rounded.Payments
        AccountType.BANK -> Icons.Rounded.AccountBalance
        AccountType.WALLET -> Icons.Rounded.AccountBalanceWallet
        AccountType.CREDIT_CARD -> Icons.Rounded.CreditCard
        AccountType.PERSON -> Icons.Rounded.Person
    }

    fun accountTypeLabel(type: AccountType): String = when (type) {
        AccountType.CASH -> "Efectivo"
        AccountType.BANK -> "Cuenta bancaria"
        AccountType.WALLET -> "Billetera digital"
        AccountType.CREDIT_CARD -> "Tarjeta de crédito"
        AccountType.PERSON -> "Persona (me debe o le debo)"
    }
}
