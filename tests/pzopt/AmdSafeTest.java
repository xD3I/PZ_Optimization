package pzopt;

/** AMD's Windows driver is told apart from NVIDIA, Intel, Mesa (Linux AMD, llvmpipe, Zink) and macOS by its GL strings. */
public class AmdSafeTest {
   public static void main(String[] args) {
      Check.check(AmdSafe.isAmdWindows("ATI Technologies Inc.", "AMD Radeon RX 9060 XT", "Windows 11"), "AMD's Windows driver");
      Check.check(AmdSafe.isAmdWindows("ATI Technologies Inc.", "AMD Radeon(TM) Graphics", "Windows 10"), "an AMD APU on Windows");
      Check.check(!AmdSafe.isAmdWindows("ATI Technologies Inc.", "AMD Radeon RX 7900 XTX", "Linux"), "not on Linux");
      Check.check(!AmdSafe.isAmdWindows("AMD", "AMD Radeon 780M Graphics (radeonsi, phoenix, LLVM 19.1.7, DRM 3.61)", "Linux"), "Mesa radeonsi");
      Check.check(!AmdSafe.isAmdWindows("NVIDIA Corporation", "NVIDIA GeForce RTX 4090/PCIe/SSE2", "Windows 11"), "NVIDIA on Windows");
      Check.check(!AmdSafe.isAmdWindows("Intel", "Intel(R) Arc(TM) A770 Graphics", "Windows 11"), "Intel on Windows");
      Check.check(!AmdSafe.isAmdWindows("Mesa", "zink Vulkan 1.3(AMD Radeon RX 6600 (RADV NAVI23))", "Windows 11"), "Zink on Windows");
      Check.check(!AmdSafe.isAmdWindows("Apple", "Apple M1 Pro", "Mac OS X"), "macOS");
      Check.check(!AmdSafe.isAmdWindows(null, null, null), "nothing known");
      System.out.println("AmdSafeTest ok");
   }
}
