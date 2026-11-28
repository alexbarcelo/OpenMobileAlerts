# kotlinx-serialization and Room ship their own consumer rules.
# Keep the PushService implementation (bound by distributors via intent action).
-keep class io.github.alexbarcelo.openmobilealerts.push.OmaPushService
