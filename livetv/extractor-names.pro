# Preserve diagnostic frames for shipped Media3 parsers, not unused code.
# No extra logging or device data is required to identify a failing reader.
-keep,allowshrinking,allowoptimization class androidx.media3.extractor.** {
    <methods>;
}
