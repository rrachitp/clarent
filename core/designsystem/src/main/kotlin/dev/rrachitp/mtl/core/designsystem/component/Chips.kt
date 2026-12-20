package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import dev.rrachitp.mtl.core.designsystem.R
import dev.rrachitp.mtl.core.designsystem.theme.Tokens

/**
 * Pick one of a few options. Chips wrap onto more lines at large font sizes instead of squeezing their labels,
 * and the selected chip shows a check mark, so the choice is not shown by colour alone.
 */
@Composable
fun <T> ChoiceChips(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTagPrefix: String? = null,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val tag = if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_${option.toString().lowercase()}") else Modifier
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option)) },
                leadingIcon =
                if (isSelected) {
                    { Icon(painterResource(R.drawable.ic_ms_check), null, Modifier.size(FilterChipDefaults.IconSize)) }
                } else {
                    null
                },
                modifier = tag,
            )
        }
    }
}
