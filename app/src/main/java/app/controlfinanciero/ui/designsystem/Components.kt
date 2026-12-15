package app.controlfinanciero.ui.designsystem

import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.db.TxSource
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.TxRow
import kotlinx.coroutines.launch

private val BarHeight = 48.dp

/** Margen lateral estándar de todo contenido dentro de una pantalla. */
fun Modifier.gutter(): Modifier = padding(horizontal = Spacing.lg)

/** Clic con una ligera contracción elástica, para botones y tarjetas grandes. */
fun Modifier.pressable(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/**
 * Estructura común de pantalla: título grande que se contrae en la barra superior al hacer scroll,
 * y contenido en una lista perezosa.
 */
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** Explicación de la pantalla: aparece tras un botón "?" en vez de ocupar lugar al pie. */
    help: String? = null,
    content: LazyListScope.() -> Unit,
) {
    val colors = Ui.colors
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp && help != null) {
        AppSheet(onDismiss = { showHelp = false }, title = "Cómo funciona") { _ ->
            help.split("\n\n").forEach { paragraph ->
                Text(paragraph, style = Type.body, color = colors.label, modifier = Modifier.padding(bottom = Spacing.md))
            }
        }
    }
    val listState = rememberLazyListState()
    val collapsed by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 56 }
    }
    val barAlpha by animateFloatAsState(if (collapsed) 1f else 0f, label = "bar")
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(Modifier.fillMaxSize().background(colors.background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = statusBar + BarHeight, bottom = Spacing.xxl),
        ) {
            item(key = "screen-title") {
                Text(
                    text = title,
                    style = Type.largeTitle,
                    color = colors.label,
                    modifier = Modifier
                        .padding(start = 20.dp, end = 20.dp, top = Spacing.xs, bottom = Spacing.md)
                        .semantics { heading() },
                )
            }
            content()
        }

        Column(Modifier.fillMaxWidth().background(colors.background.copy(alpha = barAlpha))) {
            Spacer(Modifier.height(statusBar))
            Box(Modifier.fillMaxWidth().height(BarHeight).padding(horizontal = Spacing.xs)) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.Rounded.ArrowBackIosNew, contentDescription = "Volver", tint = colors.accent, modifier = Modifier.size(20.dp))
                    }
                }
                Text(
                    text = title,
                    style = Type.headline,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp).alpha(barAlpha),
                )
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    if (help != null) {
                        IconButton(onClick = { showHelp = true }) {
                            Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = "Cómo funciona esta pantalla", tint = colors.accent)
                        }
                    }
                    actions()
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.separator.copy(alpha = colors.separator.alpha * barAlpha)))
        }
    }
}

@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.lg)).background(Ui.colors.surface),
        content = content,
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = Spacing.xl, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = Type.title, color = Ui.colors.label, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null && onAction != null) {
            Text(
                text = action,
                style = Type.subhead,
                color = Ui.colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(Radii.sm)).clickable(role = Role.Button, onClick = onAction).padding(Spacing.sm),
            )
        }
    }
}

/** Texto pequeño de ayuda debajo de un grupo. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = Type.footnote,
        color = Ui.colors.secondaryLabel,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = Spacing.sm),
    )
}

@Composable
fun RowDivider(startIndent: Dp = Spacing.lg) {
    Box(Modifier.fillMaxWidth().padding(start = startIndent).height(0.5.dp).background(Ui.colors.separator))
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, modifier: Modifier = Modifier, size: Dp = 38.dp) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(color.copy(alpha = if (Ui.colors.isDark) 0.24f else 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.53f))
    }
}

@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    /** Líneas que pueden ocupar el título y el subtítulo antes de cortarse. */
    titleLines: Int = 1,
    subtitleLines: Int = 2,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    divider: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = 56.dp)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(Spacing.md))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.body, color = Ui.colors.label, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = Type.footnote, color = Ui.colors.secondaryLabel, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(Spacing.sm))
                trailing()
            }
            if (showChevron) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Ui.colors.tertiaryLabel, modifier = Modifier.size(22.dp))
            }
        }
        if (divider) RowDivider(startIndent = if (leading != null) 66.dp else Spacing.lg)
    }
}

@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        leading = leading,
        divider = divider,
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Color(0xFF34C759),
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = Ui.colors.fill,
                    uncheckedThumbColor = Color.White,
                    uncheckedBorderColor = Color.Transparent,
                ),
            )
        },
    )
}

/** Fila de un movimiento, usada en todas las listas de la app. */
@Composable
fun TxRowItem(row: TxRow, divider: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Ui.colors
    val tx = row.tx
    val subtitle = buildList {
        if (tx.type == TxType.TRANSFER) {
            add("${row.account?.name ?: "?"} → ${row.toAccount?.name ?: "?"}")
        } else {
            tx.channel?.let(::add)
            row.account?.name?.let(::add)
            if (!tx.merchant.isNullOrBlank()) row.category?.name?.let(::add)
        }
        if (tx.source == TxSource.INSTALLMENT) tx.installmentNumber?.let { add("Cuota $it") }
        if (tx.status == TxStatus.PENDING) add("Por revisar")
        if (app.controlfinanciero.domain.Ledger.isAdjustment(tx)) add("No cuenta como gasto ni ingreso")
    }.joinToString(" · ")

    ListRow(
        title = row.title,
        subtitle = subtitle,
        modifier = modifier,
        divider = divider,
        onClick = onClick,
        leading = {
            when {
                tx.type == TxType.TRANSFER -> IconBadge(Icons.Rounded.SwapHoriz, colors.secondaryLabel)
                row.category != null -> IconBadge(AppIcons.category(row.category.icon), Color(row.category.color))
                else -> IconBadge(AppIcons.category(null), colors.secondaryLabel)
            }
        },
        trailing = {
            val (text, color) = when (tx.type) {
                TxType.INCOME -> Money.format(tx.amountCents, showPlus = true) to colors.positive
                TxType.EXPENSE -> Money.format(-tx.amountCents) to colors.label
                TxType.TRANSFER -> Money.format(tx.amountCents) to colors.secondaryLabel
            }
            Text(text, style = Type.money, color = if (tx.status == TxStatus.PENDING) colors.warning else color)
        },
    )
}

@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val colors = Ui.colors
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.sm)).background(colors.fill).padding(2.dp)) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selected
            val background by animateColorAsState(
                if (isSelected) (if (colors.isDark) Color(0xFF636366) else Color.White) else Color.Transparent,
                label = "segment",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(background)
                    .selectable(
                        selected = isSelected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = Type.footnote,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.label,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Ui.colors.accent, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(Radii.md))
            .background(color)
            .pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.headline, color = Ui.colors.onAccent)
    }
}

/** Botón de texto, para acciones secundarias o destructivas. */
@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, color: Color = Ui.colors.accent, onClick: () -> Unit) {
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Radii.md)).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.body, color = color)
    }
}

@Composable
fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val colors = Ui.colors
    val background by animateColorAsState(if (selected) colors.accent else colors.surface, label = "chip")
    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(50))
            .background(background)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading?.invoke()
        Text(label, style = Type.subhead, color = if (selected) colors.onAccent else colors.label, maxLines = 1)
    }
}

@Composable
fun ProgressTrack(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessLow), label = "progress")
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(Ui.colors.fill)) {
        Box(Modifier.fillMaxWidth(animated).height(height).clip(CircleShape).background(color))
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.xxl, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Ui.colors.fill), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Ui.colors.secondaryLabel, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(Spacing.lg))
        Text(title, style = Type.headline, color = Ui.colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Spacing.xs))
        Text(message, style = Type.subhead, color = Ui.colors.secondaryLabel, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.lg))
            PrimaryButton(actionLabel, modifier = Modifier.width(220.dp), onClick = onAction)
        }
    }
}

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    prefix: String? = null,
) {
    val colors = Ui.colors
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        prefix = prefix?.let { { Text(it, color = colors.secondaryLabel) } },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = KeyboardCapitalization.Sentences),
        shape = RoundedCornerShape(Radii.md),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedLabelColor = colors.accent,
            unfocusedLabelColor = colors.secondaryLabel,
        ),
    )
}

/**
 * Hoja inferior para crear y editar. [content] recibe `close`, que anima el cierre antes de
 * avisar a quien la abrió. [footer] queda fijo debajo del contenido y encima del teclado: ahí va
 * el botón Guardar. Con [dirty], cerrar con Atrás, deslizando o tocando fuera pregunta antes de
 * perder lo escrito; `close` cierra sin preguntar (se usa después de guardar).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    dirty: Boolean = false,
    footer: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val isDirty by rememberUpdatedState(dirty)
    var closing by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden && isDirty && !closing) {
                askDiscard = true
                false
            } else {
                true
            }
        },
    )
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        closing = true
        scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = Ui.colors.background,
        shape = RoundedCornerShape(topStart = Radii.lg, topEnd = Radii.lg),
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.lg)
                    .padding(bottom = if (footer == null) Spacing.xl else Spacing.md),
            ) {
                if (title != null) {
                    Text(
                        text = title,
                        style = Type.title,
                        color = Ui.colors.label,
                        modifier = Modifier.padding(bottom = Spacing.lg).semantics { heading() },
                    )
                }
                content(close)
            }
            if (footer != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg).padding(top = Spacing.sm, bottom = Spacing.lg)) {
                    footer(close)
                }
            }
        }
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text("¿Salir sin guardar?") },
            text = { Text("Se perderá lo que escribiste.") },
            confirmButton = {
                TextButton(onClick = {
                    askDiscard = false
                    close()
                }) { Text("Salir", color = Ui.colors.negative) }
            },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Seguir editando") } },
        )
    }
}

/** Selector de mes con flechas; no deja avanzar más allá del mes actual. */
@Composable
fun MonthSwitcher(
    month: java.time.YearMonth,
    canGoForward: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ui.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Mes anterior", tint = colors.accent)
        }
        Text(
            text = Dates.monthLabel(month),
            style = Type.headline,
            color = colors.label,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = onNext, enabled = canGoForward) {
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = "Mes siguiente",
                tint = colors.accent,
                modifier = Modifier.alpha(if (canGoForward) 1f else 0.3f),
            )
        }
    }
}
