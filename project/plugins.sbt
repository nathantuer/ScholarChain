// sbt plugins. Part of the single version ledger (docs/agents.md section 3.2).
// dependency-updater changes version values only; build-engineer owns entries and structure.

// Formatting: scalafmtCheckAll, scalafmtSbtCheck, scalafmtAll, scalafmtSbt, scalafmtOnly.
addSbtPlugin("org.scalameta" % "sbt-scalafmt" % "2.6.2")

// Fat-jar packaging for batch jobs and the services image (Provided dependencies excluded).
addSbtPlugin("com.eed3si9n" % "sbt-assembly" % "2.5.0")
