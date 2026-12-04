/* ******************************************************************************
 * Copyright (c) 2026 Max Oesterle
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Max Oesterle - initial API and implementation
 *******************************************************************************/

package tools.vitruv.multimodelocl.testsupport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Rewrites a characterization snapshot ({@code # } comments, then per case {@code ### name}, the
 * input lines and one {@code => } line per expected output line) from the current behaviour.
 * Snapshot tests offer this behind {@code -Dsnapshot.update=true}; review the diff before keeping
 * it, since the snapshot pins the behaviour.
 */
public final class Snapshots {

  /** The system property that enables rewriting snapshots. */
  public static final String UPDATE_PROPERTY = "snapshot.update";

  private Snapshots() {}

  /** Whether snapshot tests should rewrite their snapshots instead of comparing. */
  public static boolean updateRequested() {
    return Boolean.getBoolean(UPDATE_PROPERTY);
  }

  /**
   * Rewrites {@code snapshot}: keeps the comments, case names and inputs, and replaces every case's
   * expected lines by {@code compute} applied to its input (lines joined by new lines).
   */
  public static void update(Path snapshot, Function<String, List<String>> compute)
      throws IOException {
    List<String> out = new ArrayList<>();
    List<String> input = new ArrayList<>();
    boolean inCase = false;
    for (String line : Files.readAllLines(snapshot, StandardCharsets.UTF_8)) {
      if (line.startsWith("### ")) {
        if (inCase) {
          flush(out, input, compute);
        }
        out.add(line);
        input = new ArrayList<>();
        inCase = true;
      } else if (!inCase) {
        out.add(line);
      } else if (!line.startsWith("=> ") && !line.isEmpty()) {
        input.add(line);
        out.add(line);
      }
    }
    if (inCase) {
      flush(out, input, compute);
    }
    while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
      out.remove(out.size() - 1);
    }
    Files.write(snapshot, out, StandardCharsets.UTF_8);
  }

  private static void flush(
      List<String> out, List<String> input, Function<String, List<String>> compute) {
    for (String expected : compute.apply(String.join("\n", input))) {
      out.add("=> " + expected);
    }
    out.add("");
  }
}
