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

package tools.vitruv.multimodelocl.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import tools.vitruv.multimodelocl.api.ConstraintFiles;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.BatchValidationResult;
import tools.vitruv.multimodelocl.result.ConstraintResult;

/**
 * Command-line interface for MultiModelOCL compiler. Outputs JSON for easy integration with IDEs
 * and tools; the documents are described by {@link CliJson}. Every command except {@code version}
 * prints exactly one JSON document on standard output; a failure, including invalid arguments, is
 * {@code {"success":false,"error":...}} with exit status 1.
 */
@SuppressWarnings("java:S106")
public class MultiModelOclCli {

  /** Standard output: the JSON result or failure, and the version. */
  private final PrintStream out;

  /** Standard error: the usage text after invalid arguments. */
  private final PrintStream err;

  private MultiModelOclCli(PrintStream out, PrintStream err) {
    this.out = out;
    this.err = err;
  }

  /**
   * CLI entry point; exits with status 1 if the command failed.
   *
   * @param args command-line arguments; first argument selects the subcommand
   */
  public static void main(String[] args) {
    int status = run(args, System.out, System.err);
    if (status != 0) {
      System.exit(status);
    }
  }

  /**
   * Runs a command.
   *
   * @param args command-line arguments; first argument selects the subcommand
   * @param out where the JSON result or failure and the version are printed
   * @param err where the usage text is printed after invalid arguments
   * @return the exit status: 0 on success, 1 on invalid arguments or a failed command
   */
  static int run(String[] args, PrintStream out, PrintStream err) {
    MultiModelOclCli cli = new MultiModelOclCli(out, err);
    try {
      cli.execute(args);
      return 0;
    } catch (ExitException exit) {
      return exit.status;
    }
  }

  private void execute(String[] args) {
    if (args.length == 0) {
      throw invalidArguments("Missing command", true);
    }

    String command = args[0];

    try {
      switch (command) {
        case "check" -> checkConstraint(args);
        case "eval" -> evalConstraint(args);
        case "eval-batch" -> evalBatch(args);
        case "version" -> printVersion();
        default -> throw invalidArguments("Unknown command: " + command, true);
      }
    } catch (ExitException exit) {
      throw exit;
    } catch (Exception e) {
      out.println(CliJson.failure(e));
      throw new ExitException(1);
    }
  }

  private void checkConstraint(String[] args) throws IOException {
    CLIArgs parsed = parseArgs(args);
    String constraintText = Files.readString(parsed.constraintFile);

    ConstraintResult result =
        MultiModelOclEngine.forFiles(parsed.ecoreFiles, new Path[0]).evaluate(constraintText);

    out.println(CliJson.check(result));
  }

  private void evalConstraint(String[] args) throws IOException {
    CLIArgs parsed = parseArgs(args);
    String constraintText = Files.readString(parsed.constraintFile);

    ConstraintResult result =
        MultiModelOclEngine.forFiles(parsed.ecoreFiles, parsed.xmiFiles, parsed.preXmiFiles)
            .evaluate(constraintText);

    out.println(CliJson.eval(result));
  }

  /**
   * Evaluates all constraints in a file and returns individual results for each.
   *
   * <p>Loads the metamodel/instance context once for the whole batch — via {@link
   * MultiModelOclEngine#evaluateFile(Path)}, whose {@code SmartLoader} loading step unions every
   * constraint's dependencies (not just the first one's) before any evaluation starts — and then
   * evaluates the full constraint list through the parallel batch path ({@code
   * ConstraintListEvaluator}), instead of a per-constraint loop that re-loads the context on every
   * iteration.
   *
   * <p>Constraints-file parsing is left to {@link ConstraintFiles} rather than keeping a second,
   * divergent copy of the same splitting logic here — an earlier CLI copy was missing {@code
   * import} line filtering, which silently corrupted every constraint's compiled text whenever the
   * file being evaluated declared an {@code import} (breaking compilation of the whole batch).
   */
  private void evalBatch(String[] args) throws IOException {
    CLIArgs parsed = parseArgs(args);
    Integer threadPoolSize = parseThreadPoolSize(args);

    MultiModelOclEngine engine =
        MultiModelOclEngine.forFiles(parsed.ecoreFiles, parsed.xmiFiles, parsed.preXmiFiles);
    MultiModelOclEngine configured =
        threadPoolSize != null ? engine.withThreadPoolSize(threadPoolSize) : engine;
    BatchValidationResult batch = configured.evaluateFile(parsed.constraintFile);

    out.println(CliJson.batch(batch));
  }

  /**
   * Parses an optional {@code --threads <N>} argument for {@code eval-batch}, controlling how many
   * worker threads {@link MultiModelOclEngine#withThreadPoolSize(int)} distributes constraint
   * evaluation across.
   *
   * @param args full CLI argument array
   * @return the requested thread pool size, or {@code null} if {@code --threads} was not given (in
   *     which case the caller uses the engine's default thread pool size)
   */
  @SuppressWarnings("java:S127")
  private Integer parseThreadPoolSize(String[] args) {
    for (int i = 2; i < args.length; i++) {
      if ("--threads".equals(args[i]) && i + 1 < args.length) {
        String value = args[++i].trim();
        try {
          int threadPoolSize = Integer.parseInt(value);
          if (threadPoolSize < 1) {
            throw invalidArguments("--threads must be at least 1, got: " + value, false);
          }
          return threadPoolSize;
        } catch (NumberFormatException e) {
          throw invalidArguments(
              "Invalid --threads value: " + value + " (must be an integer)", false);
        }
      }
    }
    return null;
  }

  @SuppressWarnings("java:S127")
  private CLIArgs parseArgs(String[] args) {
    if (args.length < 2) {
      throw invalidArguments("Missing constraint file", true);
    }

    Path constraintFile = Path.of(args[1]);
    Path[] ecoreFiles = new Path[0];
    Path[] xmiFiles = new Path[0];
    Path[] preXmiFiles = new Path[0];

    for (int i = 2; i < args.length; i++) {
      if ("--ecore".equals(args[i]) && i + 1 < args.length) {
        ecoreFiles = paths(args[++i]);
      } else if ("--xmi".equals(args[i]) && i + 1 < args.length) {
        xmiFiles = paths(args[++i]);
      } else if ("--pre-xmi".equals(args[i]) && i + 1 < args.length) {
        preXmiFiles = paths(args[++i]);
      }
    }

    return new CLIArgs(constraintFile, ecoreFiles, xmiFiles, preXmiFiles);
  }

  /** The comma-separated paths of an option value; blank entries are ignored. */
  private static Path[] paths(String commaSeparated) {
    return Arrays.stream(commaSeparated.split(","))
        .map(String::trim)
        .filter(p -> !p.isEmpty())
        .map(Path::of)
        .toArray(Path[]::new);
  }

  /**
   * Reports invalid arguments: the message as a JSON failure on standard output, so that a caller
   * parsing it always gets JSON, and the usage text on standard error.
   *
   * @param message what is wrong
   * @param withUsage whether to print the usage text
   * @return the exception that ends the command with status 1
   */
  private ExitException invalidArguments(String message, boolean withUsage) {
    out.println(CliJson.failure(message));
    if (withUsage) {
      printUsage();
    }
    return new ExitException(1);
  }

  private void printUsage() {
    err.println(
        """
        MultiModelOCL Command Line Interface

        Usage:
          multimodelocl check <constraint-file> --ecore <files>
              Type-check constraint syntax and semantics

          multimodelocl eval <constraint-file> --ecore <files> --xmi <files> [--pre-xmi <files>]
              Evaluate single constraint against model instances

          multimodelocl eval-batch <constraints-file> --ecore <files> --xmi <files>
                                   [--pre-xmi <files>] [--threads <N>]
              Evaluate all constraints (in parallel) and return individual results

          multimodelocl version
              Print version information

        Arguments:
          <constraint-file>     Path to .ocl file with single constraint
          <constraints-file>    Path to .ocl file with multiple constraints
          --ecore <files>       Comma-separated .ecore metamodel files
          --xmi <files>         Comma-separated model instance files (the post-state)
          --pre-xmi <files>     Comma-separated model instance files of the pre-state; pre
                                 blocks are evaluated against them, post blocks against --xmi.
                                 Without it, pre/post blocks are skipped.
          --threads <N>         eval-batch only: worker threads for constraint evaluation
                                 (default: number of available processors)

        Examples:
          multimodelocl check constraints.ocl --ecore spacemission.ecore
          multimodelocl eval constraints.ocl --ecore model.ecore --xmi instance.xmi
          multimodelocl eval-batch constraints.ocl --ecore model.ecore --xmi instance.xmi
          multimodelocl eval-batch constraints.ocl --ecore model.ecore --xmi model.xmi --threads 4
          multimodelocl eval-batch constraints.ocl --ecore m.ecore --xmi m.xmi --pre-xmi old/m.xmi
        """);
  }

  private void printVersion() {
    out.println("MultiModelOCL 1.0.0");
  }

  @SuppressWarnings("java:S6218")
  record CLIArgs(Path constraintFile, Path[] ecoreFiles, Path[] xmiFiles, Path[] preXmiFiles) {}

  /** Ends a command with an exit status, after its messages were printed. */
  private static final class ExitException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;

    ExitException(int status) {
      super(null, null, false, false);
      this.status = status;
    }
  }
}
