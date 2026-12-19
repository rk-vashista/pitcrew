# Native code looks these up by name (JNI), so shrinking and renaming must leave them alone.
-keep class dev.pitcrew.runtime.llama.NativeLlama { *; }
-keep interface dev.pitcrew.runtime.llama.TokenSink { *; }
-keep class dev.pitcrew.runtime.llama.LlamaException { <init>(java.lang.String); }
