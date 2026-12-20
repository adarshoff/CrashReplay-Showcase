package com.crashreplay.feature.report

import androidx.core.content.FileProvider

/**
 * A distinct FileProvider component for generated reports.
 *
 * Needed because :core:sensors already declares one for trace exports, and two
 * providers cannot share the component name `androidx.core.content.FileProvider` in a
 * merged manifest. Subclassing is better than widening the existing provider's paths:
 * the trace grant and the report grant stay separate, each exposing exactly one
 * directory.
 */
class ReportFileProvider : FileProvider()
