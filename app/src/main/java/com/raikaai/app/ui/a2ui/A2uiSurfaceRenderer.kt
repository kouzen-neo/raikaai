package com.raikaai.app.ui.a2ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Native Jetpack Compose Material 3 renderer for [A2uiSurfaceEngine.A2uiSurfaceModel].
 * Automatically inherits RaikaAI's active Light or Dark ColorScheme.
 */
@Composable
fun A2uiSurfaceCard(
    surface: A2uiSurfaceEngine.A2uiSurfaceModel,
    onAction: (surfaceId: String, actionName: String, payloadJson: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateMap =
        remember(surface.surfaceId, surface.initialData) {
            mutableStateMapOf<String, Any>().apply {
                putAll(surface.initialData)
            }
        }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            A2uiNode(
                nodeId = surface.rootId,
                surface = surface,
                stateMap = stateMap,
                visited = emptySet(),
                depth = 0,
                onAction = onAction,
            )
        }
    }
}

@Composable
private fun A2uiNode(
    nodeId: String,
    surface: A2uiSurfaceEngine.A2uiSurfaceModel,
    stateMap: MutableMap<String, Any>,
    visited: Set<String>,
    depth: Int,
    onAction: (surfaceId: String, actionName: String, payloadJson: String) -> Unit,
) {
    if (depth >= A2uiSurfaceEngine.MAX_DEPTH || nodeId in visited) return
    val comp = surface.components[nodeId] ?: return
    val nextVisited = visited + nodeId

    when (comp.type.lowercase()) {
        "column" -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                comp.children.forEach { childId ->
                    A2uiNode(childId, surface, stateMap, nextVisited, depth + 1, onAction)
                }
            }
        }
        "row" -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                comp.children.forEach { childId ->
                    A2uiNode(childId, surface, stateMap, nextVisited, depth + 1, onAction)
                }
            }
        }
        "card" -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    comp.children.forEach { childId ->
                        A2uiNode(childId, surface, stateMap, nextVisited, depth + 1, onAction)
                    }
                }
            }
        }
        "text" -> {
            val resolvedText =
                if (comp.bindPath.isNotEmpty()) {
                    stateMap[comp.bindPath]?.toString() ?: comp.text
                } else {
                    comp.text
                }
            val style =
                when (comp.usageHint.lowercase()) {
                    "h1", "headline" -> MaterialTheme.typography.titleLarge
                    "h2", "title" -> MaterialTheme.typography.titleMedium
                    "h3", "subtitle" -> MaterialTheme.typography.titleSmall
                    "caption" -> MaterialTheme.typography.bodySmall
                    else -> MaterialTheme.typography.bodyMedium
                }
            val color =
                if (comp.usageHint.equals("caption", ignoreCase = true)) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            Text(text = resolvedText, style = style, color = color)
        }
        "badge" -> {
            val container =
                when (comp.tone.lowercase()) {
                    "error", "danger" -> MaterialTheme.colorScheme.errorContainer
                    "primary", "accent" -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.secondaryContainer
                }
            val content =
                when (comp.tone.lowercase()) {
                    "error", "danger" -> MaterialTheme.colorScheme.onErrorContainer
                    "primary", "accent" -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                }
            Surface(shape = RoundedCornerShape(50), color = container) {
                Text(
                    text = comp.text.ifBlank { comp.label },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        "divider" -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        "textfield" -> {
            val key = comp.bindPath.ifBlank { comp.id }
            val currentVal = stateMap[key]?.toString() ?: comp.defaultString
            OutlinedTextField(
                value = currentVal,
                onValueChange = { stateMap[key] = it },
                label = if (comp.label.isNotBlank()) ({ Text(comp.label) }) else null,
                placeholder = if (comp.placeholder.isNotBlank()) ({ Text(comp.placeholder) }) else null,
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        "checkbox" -> {
            val key = comp.bindPath.ifBlank { comp.id }
            val checked = (stateMap[key] as? Boolean) ?: comp.defaultBool
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = checked, onCheckedChange = { stateMap[key] = it })
                Spacer(Modifier.width(6.dp))
                Text(comp.label.ifBlank { comp.text }, style = MaterialTheme.typography.bodyMedium)
            }
        }
        "switch" -> {
            val key = comp.bindPath.ifBlank { comp.id }
            val checked = (stateMap[key] as? Boolean) ?: comp.defaultBool
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(comp.label.ifBlank { comp.text }, style = MaterialTheme.typography.bodyMedium)
                Switch(checked = checked, onCheckedChange = { stateMap[key] = it })
            }
        }
        "button" -> {
            val label = comp.label.ifBlank { comp.text }.ifBlank { comp.action?.name ?: "Action" }
            val onClick = {
                val act = comp.action
                val payload = JSONObject()
                act?.staticContext?.forEach { (k, v) -> payload.put(k, v) }
                if (act != null && act.contextKeys.isNotEmpty()) {
                    act.contextKeys.forEach { k -> payload.put(k, stateMap[k] ?: "") }
                } else {
                    stateMap.forEach { (k, v) -> payload.put(k, v) }
                }
                onAction(surface.surfaceId, act?.name ?: label, payload.toString())
            }
            if (comp.usageHint.equals("secondary", ignoreCase = true) || comp.usageHint.equals("outlined", ignoreCase = true)) {
                OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp)) {
                    Text(label)
                }
            } else {
                Button(onClick = onClick, shape = RoundedCornerShape(12.dp)) {
                    Text(label)
                }
            }
        }
    }
}
