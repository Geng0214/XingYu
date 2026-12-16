param([switch]$Device)
$ErrorActionPreference = 'Stop'
$suites = @(
    'CoreNotesTest', 'MemoryTest', 'MemoryExtractionTest', 'PrivateChatContextTest',
    'RequestContextTest', 'ChatCoordinatorTest', 'ModelUsageTest', 'BackupTest',
    'DailyBackupsTest', 'PlannerCalendarTest', 'PlannerTest', 'LifePlannerTest',
    'GroupRequestContextTest'
)
$tasks = @(':app:testDebugUnitTest')
foreach ($suite in $suites) {
    $tasks += @('--tests', "*.$suite")
}
if ($Device) {
    $classes = @('CoreNotesUiTest', 'CoreNotesAndroidTest', 'MemoryAndroidTest', 'BackupAndroidTest', 'MigrationAndroidTest', 'PlannerAndroidTest', 'ProactiveContactAndroidTest') |
        ForEach-Object { "com.ai.assistance.operit.$_" }
    $tasks += @(':app:connectedDebugAndroidTest', "-Pandroid.testInstrumentationRunnerArguments.class=$($classes -join ',')")
}
& (Join-Path $PSScriptRoot 'build.ps1') -EvidenceStage MEMORY_1 -Tasks $tasks
