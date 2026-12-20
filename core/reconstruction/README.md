# core/reconstruction — proprietary engine (not included)

This module holds CrashReplay's core engine. Its implementation is **not part of the
public repository**:

- crash detection and its thresholds
- reconstruction of speed, braking, swerving and impact side
- verification of the rider's statement against the sensor data
- Crash Match (signed records and the two-phone physics cross-check)
- the synthetic crash-trace generator and the unit tests for all of the above

Only the shared data formats are published here (`Claim`, `EventTimeline`,
`EventTimelineJson`, `StatementRecord`, `TimelineNote`, `GroundTruth`,
`SyntheticTraceWriter`), so the rest of the app can be read in full.

Because the engine is withheld, this repository does not build on its own. The complete
source is available to competition evaluators on request: theadarsh.ai@gmail.com

Copyright (c) 2026 Adarsh Velmurugan. All rights reserved. See `LICENSE`.
