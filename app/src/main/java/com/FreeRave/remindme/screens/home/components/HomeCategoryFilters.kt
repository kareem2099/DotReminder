package com.FreeRave.remindme.screens.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.Category
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.screens.category.builtInCategories
import com.FreeRave.remindme.screens.category.categoryColorArgb

internal fun resolveCategoryColorMap(categories: List<Category>): Map<String, Color> {
    val map = mutableMapOf<String, Color>()
    builtInCategories.forEach { template ->
        categoryColorArgb(template.colorHex)?.let { map[template.name] = Color(it) }
    }
    categories.forEach { cat ->
        categoryColorArgb(cat.colorHex)?.let { map[cat.name] = Color(it) }
    }
    return map
}

@Composable
internal fun HomeCategoryFilters(
    categories: List<Category>,
    selected: String?,
    onSelect: (String?) -> Unit,
    reminders: List<Reminder> = emptyList(),
    categoryColors: Map<String, Color> = resolveCategoryColorMap(categories)
) {
    val countsByName = remember(reminders) {
        reminders.groupingBy { it.category }.eachCount()
    }
    val orderedNames = remember(categories, countsByName, selected) {
        val allNames = (
            builtInCategories.map { it.name } +
                categories.filterNot { it.isPredefined }.map { it.name } +
                countsByName.keys.filter { it.isNotBlank() }
            ).distinct()
        val active = allNames.filter { (countsByName[it] ?: 0) > 0 || it == selected }
        val display = if (active.isNotEmpty()) active else allNames
        display.sortedWith(compareByDescending<String> { countsByName[it] ?: 0 }.thenBy { it })
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "all") {
            CategoryChip(
                label = stringResource(R.string.home_all_categories),
                selected = selected == null,
                dotColor = null,
                onClick = { onSelect(null) }
            )
        }
        items(orderedNames, key = { "category:$it" }) { name ->
            val count = countsByName[name] ?: 0
            val label = if (count > 0) "$name · $count" else name
            CategoryChip(
                label = label,
                selected = selected == name,
                dotColor = categoryColors[name],
                onClick = { onSelect(if (selected == name) null else name) }
            )
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    selected: Boolean,
    dotColor: Color?,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = dotColor?.let { color ->
            { Box(Modifier.size(8.dp).background(color, CircleShape)) }
        },
        label = { Text(label) },
        shape = RoundedCornerShape(14.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            selectedLabelColor = MaterialTheme.colorScheme.primary
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        )
    )
}
