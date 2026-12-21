extension {
    name = "extensions/extension.mpe"
}

android {
    namespace = "app.template.extension"
}

// Compile against RecyclerView APIs supplied by Samsung Music at runtime.
// The dependency is compile-only and is not packaged into the extension.
dependencies {
    compileOnly("androidx.recyclerview:recyclerview:1.3.2")
}
