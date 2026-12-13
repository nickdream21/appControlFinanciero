package app.controlfinanciero.ui.designsystem

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.controlfinanciero.data.db.CategoryEntity

/**
 * Selector de categoría en dos niveles: al elegir una categoría que tiene subcategorías
 * (Servicios → Internet, Luz…), aparece debajo una segunda fila para precisar.
 *
 * @param onSelect recibe la nueva categoría, o null si se desmarcó la que estaba.
 * @param wrap true para acomodar en varias líneas; false para filas que se deslizan.
 */
@Composable
fun CategoryPicker(
    categories: List<CategoryEntity>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    wrap: Boolean = true,
    icons: Boolean = true,
) {
    val known = categories.mapTo(HashSet()) { it.id }
    val selected = categories.firstOrNull { it.id == selectedId }
    val rootId = selected?.parentId?.takeIf { it in known } ?: selected?.id
    // Una subcategoría cuya categoría principal no está en la lista se muestra como principal.
    val roots = categories.filter { it.parentId == null || it.parentId !in known }
    val children = if (rootId == null) emptyList() else categories.filter { it.parentId == rootId }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ChipLine(wrap) {
            roots.forEach { c -> CategoryChip(c, c.id == rootId, icons) { onSelect(if (selectedId == c.id) null else c.id) } }
        }
        if (children.isNotEmpty()) {
            ChipLine(wrap) {
                children.forEach { c -> CategoryChip(c, c.id == selectedId, icons) { onSelect(if (selectedId == c.id) rootId else c.id) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipLine(wrap: Boolean, content: @Composable () -> Unit) {
    if (wrap) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) { content() }
    } else {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) { content() }
    }
}

@Composable
private fun CategoryChip(category: CategoryEntity, selected: Boolean, icon: Boolean, onClick: () -> Unit) {
    Chip(
        label = category.name,
        selected = selected,
        leading = if (!icon) null else {
            {
                Icon(
                    AppIcons.category(category.icon),
                    contentDescription = null,
                    tint = if (selected) Ui.colors.onAccent else Color(category.color),
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        onClick = onClick,
    )
}
