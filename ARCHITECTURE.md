# MultiModelOCL Architecture

## Modules

| Module | Content |
|---|---|
| `allinstances/` | Index of the instances of every class, behind `allInstances()` |
| `language/` | Grammar, compiler, evaluator, Java API and CLI |
| `language-server/` | LSP4J language server: diagnostics, completion, hover, signature help, semantic tokens |
| `vscode-extension/` | VS Code extension (TypeScript): grammar, language client, CodeLens runs over the CLI |

## Compilation Pipeline

A constraint is compiled once and can then be evaluated against models (`compiler/`):

1. **Parse** — ANTLR4 grammar `language/src/main/antlr4/.../MultiModelOCL.g4`. The ANTLR-generated
   lexer and parser are in the root package.
2. **Symbol table** (`symboltable/`) — `SymbolTableBuilder` builds the scopes of `self`, `let`
   variables, iterator variables, operation parameters and `result`.
3. **Type check** (`typechecker/`) — `TypeCheckVisitor` computes the `Type` of every node and
   reports errors before any evaluation. The rules of each operation family are in their own class
   (`CollectionOperationTyping`, `StringOperationTyping`, `MirrorOperationTyping`, …);
   `LifecycleTyping` checks where `@pre`, `oclIsNew()` and `result` are allowed.
4. **Analysis** (`analysis/`) — `OclAnalyzer` combines parsing, symbol table and type check for the
   compiler and the language server; `SingleValueAnalysis` finds the expressions that are always
   single-valued.
5. **Evaluate** (`evaluator/`) — `EvaluationVisitor` evaluates the type-checked tree to a `Value`
   (a collection of `OCLElement`s). The operation families delegate to their evaluation classes.
   `ErrorFreeAnalysis` decides which decided operands of `and`/`or`/`implies` can be skipped
   without hiding an error.

### Pre- and Postconditions

`StateRuns` evaluates a compiled constraint in up to two runs over the same type-checked tree:

- **Post-state run** against the models given for evaluation: the invariants and the `post`
  blocks. `@pre` and `oclIsNew()` look up the counterpart of an object in the `PreState`
  (`PreStateEvaluation`).
- **Pre-state run** against `PreState.model()`: the `pre` blocks, if there are any.

Without a pre-state there is only the first run, and `pre`/`post` blocks are skipped with a
`PRE/POST SKIPPED:` warning. For files, `adapter/emf/SnapshotPreState` matches the objects of the
two snapshots by model file name and URI fragment.

## Packages of `language`

The packages are layered; a layer uses only layers below it (checked by `ArchitectureTest`):

| Layer | Package | Content |
|---|---|---|
| Parser | root | ANTLR-generated lexer and parser |
| Common | `common` | `ErrorCollector`, `CompileError`, edit distance for suggestions |
| Source | `source` | Splitting `.ocl` files into constraint units, source positions |
| Model | `model` | `ModelAccess` (models and metamodels), `PreState`, Ecore lookup |
| Types | `types` | `Type`, multiplicities, `MirrorType`, EMF type mapping |
| Introspection | `introspection` | The read-only mirror operations of linguistic navigation |
| SymbolTable | `symboltable` | Scopes and symbols |
| TypeChecker | `typechecker`, `operations` | Type rules; the operation catalog `OclOperations` |
| Analysis | `analysis` | `OclAnalyzer`, `SingleValueAnalysis` |
| Evaluator | `evaluator..` | `EvaluationVisitor`, values, operation semantics |
| Result | `result` | `ConstraintResult`, `BatchValidationResult`, `Violation` |
| Compiler | `compiler` | `MultiModelOCLCompiler`, `PreparedConstraint`, `StateRuns`, parallel `ConstraintListEvaluator` |
| Adapter | `adapter..` | EMF files: `MetamodelWrapper`, `SmartLoader`, `SnapshotPreState` |
| Api | `api` | `MultiModelOclEngine`, `ConstraintFiles` |
| Top | `cli` | `MultiModelOclCli` |

## Key Design Decisions

- **Everything is a collection** (OCL#): there is no null; a missing value is the empty
  collection, which propagates through operations.
- **Static typing first**: no constraint is evaluated that did not type-check.
- **Smart loading**: `SmartLoader` loads only the metamodels and instance files that a constraint
  needs.
- **Immutable types and values**: operations create new collections.
- **One catalog of operations**: `OclOperations` drives the suggestions of the compiler; tests check
  that every operation of the grammar has a type rule, an evaluation, documentation in the
  language server and an entry in the README.

## Language Server and Extension

The language server reuses `OclAnalyzer` for diagnostics and knows the operations through
`OclOperationDocs`. The extension starts it over stdio, and runs constraints by calling the CLI
(`eval-batch`, `eval`) with the metamodels of the nearest `ecore/` folder, the models of
`instances/` and, if present, the pre-state of `pre-instances/` (`--pre-xmi`).
