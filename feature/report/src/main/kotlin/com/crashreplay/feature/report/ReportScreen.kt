package com.crashreplay.feature.report

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Shows the report before it becomes a PDF, and shares it only on an explicit tap.
 *
 * The preview is the English document exactly as it will be printed, including the
 * line saying where the summary came from. A rider about to hand this to an insurer
 * should be able to see what is in it first, and see which sentence a machine wrote.
 */
@Composable
fun ReportScreen(viewModel: ReportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (state.phase) {
            ReportPhase.LOADING -> Row(
                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.report_loading))
            }

            ReportPhase.FAILED -> Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        state.error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = { viewModel.generatePdf() }) {
                        Text(stringResource(R.string.report_retry))
                    }
                }
            }

            else -> {
                LanguagePicker(
                    selected = state.regionalLanguage,
                    onSelect = viewModel::selectLanguage,
                )

                state.prose?.let { ProvenanceCard(it) }

                state.document?.let { DocumentPreview(it) }

                // The second language is shown too, not only written into the PDF: the
                // first version previewed English alone, so picking Hindi looked like it
                // did nothing.
                state.regionalDocument?.let { DocumentPreview(it) }

                Actions(
                    state = state,
                    onGenerate = viewModel::generatePdf,
                    onShare = { file ->
                        context.startActivity(ReportSharing.shareIntent(context, file))
                    },
                )
            }
        }
    }
}

@Composable
private fun LanguagePicker(
    selected: ReportLanguage?,
    onSelect: (ReportLanguage?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.report_language_label),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.report_language_none)) },
            )
            ReportLanguage.entries
                .filter { it != ReportLanguage.ENGLISH }
                .forEach { language ->
                    FilterChip(
                        selected = selected == language,
                        onClick = { onSelect(language) },
                        label = { Text(language.displayName) },
                    )
                }
        }
    }
}

/**
 * Says plainly which sentences a machine wrote and what that cost.
 *
 * Hiding this would make the app look more polished and would be the exact dishonesty
 * the project is arguing against. When the model's output was rejected, the reason is
 * on screen too.
 */
@Composable
private fun ProvenanceCard(prose: ProseResult) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when (prose.source) {
                    ProseSource.MODEL -> stringResource(R.string.report_source_model)
                    ProseSource.TEMPLATE -> stringResource(
                        R.string.report_source_template,
                        prose.note.orEmpty(),
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
            )

            if (prose.attempts > 0) {
                Text(
                    stringResource(
                        R.string.report_prose_cost,
                        prose.latencyMs.toInt(),
                        prose.accelerator?.name ?: "-",
                        prose.attempts,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (prose.rejectedPhrases.isNotEmpty() || prose.rejectedNumbers.isNotEmpty()) {
                val rejected = (
                    prose.rejectedPhrases.map { it.word } + prose.rejectedNumbers
                    ).distinct().joinToString(", ")
                Text(
                    "Rejected before printing: $rejected",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun DocumentPreview(document: ReportDocument) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(document.title, style = MaterialTheme.typography.headlineSmall)
            Text(
                document.subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            document.header.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }

            document.sections.forEach { section ->
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(section.heading, style = MaterialTheme.typography.titleSmall)
                section.paragraphs.forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                section.quote?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontStyle = FontStyle.Italic,
                        ),
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                section.table?.let { PreviewTable(it) }
            }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text(
                document.disclaimer,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PreviewTable(table: ReportTable) {
    // Scrolls sideways rather than squeezing the evidence column into one word a line.
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(Modifier.padding(vertical = 4.dp)) {
            table.columns.forEach { column ->
                Text(
                    column,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(150.dp).padding(end = 6.dp),
                )
            }
        }
        table.rows.forEach { row ->
            Row(
                Modifier
                    .padding(vertical = 3.dp)
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                row.forEach { cell ->
                    Text(
                        cell,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier.width(150.dp).padding(end = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Actions(
    state: ReportUiState,
    onGenerate: () -> Unit,
    onShare: (java.io.File) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onGenerate,
            enabled = state.canWrite,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.phase == ReportPhase.WRITING) {
                CircularProgressIndicator(
                    modifier = Modifier.height(18.dp).width(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.report_generating))
            } else {
                Text(stringResource(R.string.report_generate))
            }
        }

        state.pdf?.let { file ->
            Text(
                stringResource(R.string.report_written, file.name),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            // Constraint #3: this is the only way data leaves the device, and it
            // happens only here, on a tap.
            OutlinedButton(
                onClick = { onShare(file) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.report_share))
            }
        }
    }
}
