package pzni.slim;

import java.nio.file.*;
import java.util.Collection;
import org.graalvm.nativeimage.hosted.Feature;

/** Runs inside the image builder. It looks for its own libraries in a folder for Android's C library too, which no GraalVM has, and ends there; ours are in another one. */
public final class Android implements Feature {
   @Override public String getDescription() { return "Android's C library is not in GraalVM's folder (PZ Optimization launcher)"; }

   @SuppressWarnings("unchecked") @Override public void beforeAnalysis(BeforeAnalysisAccess access) {
      try {
         Object libraries = access.getClass().getMethod("getNativeLibraries").invoke(access);
         ((Collection<String>) libraries.getClass().getMethod("getLibraryPaths").invoke(libraries)).removeIf(p -> !Files.isDirectory(Path.of(p)));
      } catch (ReflectiveOperationException e) { throw new IllegalStateException("not the builder this was written for", e); }
   }
}
