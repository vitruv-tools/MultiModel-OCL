# MultiModelOCL
[![GitHub Action CI](https://github.com/vitruv-tools/MultiModel-OCL/actions/workflows/ci.yml/badge.svg)](https://github.com/vitruv-tools/MultiModel-OCL/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/release/vitruv-tools/MultiModel-OCL.svg)](https://github.com/vitruv-tools/MultiModel-OCL/releases/latest)
[![Issues](https://img.shields.io/github/issues/vitruv-tools/MultiModel-OCL.svg)](https://github.com/vitruv-tools/MultiModel-OCL/issues)

A domain-specific language for evaluating OCL constraints across multiple EMF metamodels.

## Overview

MultiModelOCL lets you write OCL constraints that span several metamodels of one project and
evaluate them against the model files. It implements OCL# semantics for null-safe, type-safe
constraint evaluation with full EMF integration.

**Key Features:**
- **Cross-Metamodel Constraints**: Reference entities of different metamodels in one constraint
- **OCL# Semantics**: The everything-is-a-collection value model has no null pointer errors
- **Type Safety**: Full static type checking before evaluation
- **Pre- and Postconditions**: `pre`/`post` blocks of operation contexts, evaluated on two model
  snapshots (before and after)
- **Linguistic Navigation**: Read-only access to the Ecore meta-level (`introspect()`, `#…#`)
- **Language Server**: Diagnostics, completion, hover and signature help over LSP
- **VS Code Extension**: Syntax highlighting, inline results, constraint explorer

Based on: Steinmann, F., Clarisó, R., Gogolla, M. (2025). ["Meet OCL♯, a relational object
constraint language"](https://link.springer.com/article/10.1007/s10270-025-01286-1).

## Quick Start

### Installation

**Prerequisites:** Java 21 or higher, VS Code (for the extension).

1. Download the latest release from [Releases](https://github.com/vitruv-tools/MultiModel-OCL/releases).
2. In VS Code, open the **Extensions** view (`Ctrl+Shift+X`), click `···` → **Install from VSIX...**
   and select `multimodelocl-X.X.X.vsix`.
3. Open an `.ocl` file: you should see syntax highlighting and `▶` run buttons above the
   constraints.

### Project Structure

```
model/src/main/
├── constraints.ocl      # the constraints
├── ecore/               # the metamodels (.ecore)
│   ├── spaceMission.ecore
│   └── satelliteSystem.ecore
├── instances/           # the models; the post-state of pre/post blocks
│   ├── voyager.spacemission
│   └── hubble.satellitesystem
└── pre-instances/       # optional: the models before the operation (pre-state)
    └── voyager.spacemission
```

- Instance files can have any extension (`.xmi`, `.spacemission`, …).
- The extension takes the nearest `ecore/` and `instances/` folders at or above the constraint
  file, and `pre-instances/` next to that `instances/` folder.
- Without `pre-instances/`, `pre`/`post` blocks are skipped with a notice; invariants run as usual.

### Your First Constraint

```ocl
-- every spacecraft has a positive mass
context spaceMission::Spacecraft inv positiveMass:
  self.mass > 0

-- the satellites weigh more than the spacecraft
context spaceMission::Spacecraft inv satelliteMassCheck:
  satelliteSystem::Satellite.allInstances()
    .collect(sat | sat.massKg)
    .sum() > self.mass
```

### Running Constraints

#### In VS Code

- `▶` above a constraint runs it, `▶ Run All` at the top of the file runs all of them.
- A violated constraint shows its first violation at the end of its header line, all of them on
  hover; compilation errors are underlined.
- The output panel **MultiModelOCL** shows the details.

#### Command Line

```bash
# all constraints of a file
java -jar multimodelocl.jar eval-batch constraints.ocl \
  --ecore ecore/spaceMission.ecore,ecore/satelliteSystem.ecore \
  --xmi instances/voyager.spacemission,instances/hubble.satellitesystem

# with a pre-state for pre/post blocks
java -jar multimodelocl.jar eval-batch constraints.ocl \
  --ecore ecore/spaceMission.ecore \
  --xmi instances/voyager.spacemission \
  --pre-xmi pre-instances/voyager.spacemission

# type-check only
java -jar multimodelocl.jar check constraints.ocl --ecore ecore/spaceMission.ecore
```

`eval` evaluates a file with a single constraint; `eval-batch` also takes `--threads <N>`.

**JSON Output** (abridged):
```json
{
  "success": true,
  "constraints": [
    { "name": "positiveMass", "success": true, "satisfied": true },
    {
      "name": "satelliteMassCheck",
      "success": true,
      "satisfied": false,
      "warnings": ["[WARNING] satelliteMassCheck\nModel   : voyager.spacemission\nObject  : Spacecraft(...)"]
    }
  ]
}
```

## Language Reference

### Key Differences from Standard OCL

| plain OCL                      | MultiModelOCL                                |
|---                             |---                                           |
| `->` for collection navigation | `.` for all navigation                       |
| `<>` for inequality            | `!=`                                         |
| null / invalid                 | Empty collection `[]`                        |
| unqualified class names        | `metamodel::Class` in contexts and types     |

Indexing is 1-based, as in OCL.

### Type System

Everything is a collection (OCL#):

| Notation | Meaning | Example |
|---|---|---|
| `¡T!` | Singleton (exactly 1) | `self.mass` (an `EInt`) |
| `[]` | Empty / null | failed lookup |
| `{T}` | Set (unique, unordered) | |
| `[T]` | Sequence (ordered) | |
| `{{T}}` | Bag (non-unique, unordered) | |
| `⟨T⟩` | OrderedSet (unique, ordered) | |
| `?T?` | Optional (0 or 1) | `self.name` (an `EString` with lower bound 0) |

A single-valued feature with lower bound 0 is optional `?T?` when EMF may return `null` for it:
every reference, and every attribute of an object type (`EString`, `EIntegerObject`, `EDate`, …)
without default value. Attributes of a primitive type (`EInt`, `EBoolean`, …), enums and attributes
with a default value always have a value and stay `¡T!`.

An empty value propagates: operations, comparisons and the logical operators (`and`, `or`, `not`,
`implies`, `xor`) with an empty operand give an empty result, and a constraint whose result is
empty counts as violated. A cast between classes is checked like at runtime: an upcast keeps
`¡T!`, a downcast gives `?R?`; a cast between classes that no class extends both is a type error.

**EMF data types:** `EInt`, `ELong`, `EShort`, `EByte` and `EBigInteger` are `Integer` (64 bits),
`EFloat` is `Float`, `EDouble` and `EBigDecimal` are `Real`, `EBoolean` is `Boolean`, `EString`
and `EChar` are `String`, an `EEnum` is its enumeration type.

### Constraint Format

```ocl
-- Comments start with a double dash
context MetamodelName::ClassName inv invariantName:
  expression
```

The invariant name is optional. Annotations go between the `:` and the body, each at most once:

```ocl
context spaceMission::Spacecraft inv massCheck:
  @severity WARNING
  @message "Spacecraft mass must be positive"
  self.mass > 0
```

`@severity` is one of `CRITICAL`, `MAJOR`, `WARNING` (default), `MINOR`, `INFO`. `@message`
replaces the generated violation message.

**Context lists:** `context {A, B} inv: …` checks one invariant for the instances of unrelated
classes. `self` offers the features that every listed class has with the same type.

```ocl
context {spaceMission::Payload, spaceMission::Astronaut} inv namedThing:
  self.name.size() > 0
```

### Pre- and Postconditions

As in standard OCL, `pre` and `post` blocks belong to an operation context
`context pkg::Class::operation(params) : ReturnType`. Invariants are not allowed there, and `pre`
and `post` are not allowed in a class context.

Models are files, so an operation is described by two snapshots of the models: the state before
(`--pre-xmi`, `pre-instances/`) and the state after (`--xmi`, `instances/`).

- `pre` blocks are evaluated on the pre-state, for every instance of the class in the pre-state.
- `post` blocks are evaluated on the post-state, for every instance of the class in the
  post-state. Only there:
  - `expr@pre` evaluates `expr` (a navigation, `allInstances()`, a mirror operation) in the
    pre-state; for an object that is new, `self.attr@pre` is empty.
  - `x.oclIsNew()` is true if `x` has no counterpart in the pre-state.
  - `result` is the operation's result (its return type is required).
- Operation parameters and `result` have no value in a snapshot and evaluate to empty.

Pre- and post-state objects are matched by the model file name and the URI fragment of the object
(its XMI id, or its containment path), with the same class. Metamodel objects are the same in
both states.

```ocl
context spaceMission::Spacecraft::launch()
  pre ready: self.operational
  post massKept: self.mass == self.mass@pre
  post noNewPayloads: self.payloads.forAll(p | not p.oclIsNew())
```

### Supported Operations

**Collection:**
- query: `includes(v)`, `excludes(v)`, `includesAll(c)`, `excludesAll(c)`, `count(v)`,
  `size()`, `isEmpty()`, `notEmpty()`, `first()`, `last()`, `at(i)` (1-based)
- modification: `including(v)`, `excluding(v)`, `union(c)`, `intersection(c)`,
  `symmetricDifference(c)`, `append(v)`, `prepend(v)`, `insertAt(i, v)`,
  `subSequence(start, end)`, `reverse()`, `flatten()`, `lift()`
- conversion: `asSet()`, `asBag()`, `asSequence()`, `asOrderedSet()`
- aggregation: `sum()`, `avg()`, `min()`, `max()`

**Iterators:** `select(x | cond)`, `reject(x | cond)`, `collect(x | expr)`,
`collectNested(x | expr)`, `forAll(x | cond)`, `exists(x | cond)`, `one(x | cond)`,
`any(x | cond)`, `isUnique(x | expr)`, `sortedBy(x | expr)`,
`iterate(x; acc : Type = init | expr)`, `closure(x | expr)` — every element reachable by
applying `expr` transitively, each once (e.g. `self.closure(i | i.next)`); a source element only
if `expr` reaches it again; an ordered set in depth-first pre-order for ordered sources. `expr`
must yield elements of the source's type. A closure that reaches more than 1 000 000 elements
(system property `multimodelocl.closure.limit`) stops with an error. `closure` is a keyword, so a
feature named `closure` can no longer be navigated directly.

**Classifier:** `allInstances()` — all instances of a type (and its subtypes);
`allDirectInstances()` — instances whose class is exactly the type; `allIndirectInstances()` —
instances of proper subtypes

**Arithmetic:** `+`, `-`, `*`, `/`, unary `-`

**Numeric:** `abs()`, `floor()`, `ceil()`, `ceiling()`, `round()`, `div(n)`, `mod(n)`

**Comparison:** `<`, `<=`, `>`, `>=`, `==`, `!=`

**Boolean:** `and`, `or`, `xor`, `not`, `implies`

**String:** `concat(s)`, `length()`, `size()`, `toUpper()`, `toLower()`,
`substring(start, end)`, `indexOf(s)`, `equalsIgnoreCase(s)`, `toInteger()`, `toReal()`,
`characters()`, `matches(pattern)`, `substituteAll(pattern, replacement)`,
`substituteFirst(pattern, replacement)`, `tokenize(delimiters)`

**Pre/post** (in `post` blocks): `expr@pre`, `oclIsNew()`, `result`

**Type Operations:**
```ocl
oclIsKindOf(pkg::Type)           -- instance of the type or a subtype
oclIsTypeOf(pkg::Type)           -- exact type
oclIsIndirectKindOf(pkg::Type)   -- instance of a proper subtype
oclAsType(pkg::Type)             -- checked cast
oclType()                        -- the type of the value
```

**Classes as values:** `c.oclInstances()`, `c.oclSubtypes()`, `c.oclAllSubtypes()` (see below)

**Linguistic navigation:** `introspect()`, `element()` and on mirrors `eClass()`, `eContainer()`,
`eContainingFeature()`, `eContents()`, `eAllContents()`, `eGet(f)`, `eIsSet(f)`, `eIsProxy()`,
`eResource()` (see below)

**Control Flow:**
```ocl
if condition then expr1 else expr2 endif
let x = expr in body
let x = 1, y = 2 in x + y    -- multiple bindings
```

The type of a type operation may also be an enumeration, unqualified as in its literals (`Color`,
cf. `Color::RED`) or qualified (`pkg::Color`). Every model element is an `ecore::EObject`.

### Classes as Values

A qualified class name in value position is its `ecore::EClass`: `pkg::C.name`,
`self.introspect().eClass() == pkg::C`. Only as the receiver of `allInstances()`,
`allDirectInstances()` or `allIndirectInstances()` it stands for the type.

| Operation | Result | |
|---|---|---|
| `x.oclType()` | the type of `x` | the class of an object, the `ecore::EEnum` of an enum value, the data type of a data value |
| `c.oclInstances()` | `{ecore::EObject}` | all instances of a (computed) class `c : ecore::EClass` |
| `c.oclSubtypes()` | `{ecore::EClass}` | direct subclasses in all loaded metamodels |
| `c.oclAllSubtypes()` | `{ecore::EClass}` | direct and indirect subclasses (not `c` itself) |
| `ecore::EClass.allInstances()` | `⟨ecore::EClass⟩` | all classes of all loaded metamodels |

`allInstances()` of an Ecore class (`ecore::EClass`, `ecore::EPackage`, …) ranges over the
elements of the loaded metamodels, and so does a `context ecore::EClass`.

```ocl
context spaceMission::Mission inv:
  self.oclType() == spaceMission::Mission
  and self.oclType().ePackage.name == "spaceMission"
```

### Linguistic Navigation (Ecore Meta-Level)

`o.introspect()` returns a read-only *mirror* of a model element on the Ecore meta-level, of type
`Mirror(T)`. A mirror offers only side-effect-free `EObject` operations; `m.element()` returns to
the model element. Results that are model elements are again mirrors.

| Operation on a mirror | Result | Notes |
|---|---|---|
| `eClass()` | `ecore::EClass` | an ordinary Ecore object: `.name`, `.eAllAttributes`, … |
| `eContainer()` | `?Mirror(ecore::EObject)?` | empty for a root |
| `eContainingFeature()` | `?ecore::EStructuralFeature?` | empty for a root |
| `eContents()` | `⟨Mirror(ecore::EObject)⟩` | in containment order |
| `eAllContents()` | `⟨Mirror(ecore::EObject)⟩` | pre-order |
| `eGet(f)` | `{{Unknown}}` | must be cast before a type-dependent use; mirrors if `f` is an `ecore::EReference` |
| `eIsSet(f)` | `Boolean` | whether `f` is set |
| `eIsProxy()` | `Boolean` | whether the element is an unresolved proxy |
| `eResource()` | `?String?` | the URI of the model file that holds the element |
| `element()` | `T` | back to the model level |

**Shorthand `#…#`:** `x.#e1. … .en#` means `x.introspect().e1. … .en`, followed by `element()`
if the chain ends on mirrors. `#…#` cannot be nested; `@pre` goes inside
(`self.#eContainer()@pre#`).

```ocl
context spaceMission::Payload inv inSpacecraft:
  self.#eContainer()#.forAll(c | c.oclIsKindOf(spaceMission::Spacecraft))

context spaceMission::Spacecraft inv:
  self.#eClass().name# == "Spacecraft"
```

### Cross-Metamodel Constraints

Reference types of several metamodels in one expression with qualified names:

```ocl
context spaceMission::Spacecraft inv:
  satelliteSystem::Satellite.allInstances()
    .collect(s | s.massKg)
    .sum() > self.mass
```

## Examples

[examples/exampleproject](examples/exampleproject) is a complete project
(`model/src/main/{constraints.ocl, ecore, instances}`) with single- and cross-metamodel
constraints, and `Main.java` shows the Java API.

## VS Code Extension

- **Syntax and semantic highlighting**, including the meta-level of linguistic navigation
- **Language server**: diagnostics while typing, completion, hover, signature help
- **CodeLens**: `▶ Run All` and `▶` per constraint, with inline results
- **Constraint explorer** in the Test view

### Extension Settings

```json
{
  "multimodelocl.compilerPath": "/path/to/multimodelocl.jar",
  "multimodelocl.languageServerPath": "/path/to/language-server.jar"
}
```

Leave them empty to use the bundled JARs. They are read only from the user settings.

## Building from Source

### Prerequisites

- Java 21+
- Maven 3.9+ (or the included wrapper `./mvnw`)
- Node.js 20+ and npm (for the extension)

### Full Build

```bash
./mvnw clean install
```

This builds the four modules in order:
1. `allinstances/` → the `allInstances()` index used by the evaluator
2. `language/` → the library jar and the standalone CLI `…-cli.jar` (compiler and evaluator)
3. `language-server/` → the shaded language server jar
4. `vscode-extension/` → copies both jars into `lib/` and packages the `.vsix`

### Run Tests

```bash
./mvnw clean test             # Java tests, without those tagged "slow"
./mvnw clean test -P all-tests
cd vscode-extension && npm test   # extension tests
```

Coverage report: `language/target/site/jacoco/index.html`

## Adding an Operation

A new built-in operation touches these places; `OperationCoverageTest`, `ReadmeOperationsTest` and
`OclOperationDocsCoverageTest` fail until the wiring is complete:

1. **Grammar** (`language/src/main/antlr4/.../MultiModelOCL.g4`): a labeled alternative in the rule
   of its family, e.g. `| 'trim' '(' ')' # trimOp` in `stringOpCS`, and the keyword in the
   fallback alternative `opMissingParens` of `operationCall` (and in `noArgOpWithArgs` if it takes
   no arguments). The name becomes a keyword.
2. **Type rule:** a one-line `visitTrimOp` in `TypeCheckVisitor` delegating to the family's typing
   class (`StringOperationTyping`, `CollectionOperationTyping`, …).
3. **Runtime semantics:** a one-line `visitTrimOp` in `EvaluationVisitor` delegating to the
   family's evaluation class (`StringOperationEvaluation`, …).
4. **Catalog:** `add(STRING, "trim")` in `operations/OclOperations.java`; it drives the "did you
   mean" suggestions.
5. **Documentation:** an entry in `OclOperationDocs` of the language server and the operation in
   [Supported Operations](#supported-operations) above.

## Java API

```java
import java.nio.file.Path;
import tools.vitruv.multimodelocl.api.ConstraintFiles;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.BatchValidationResult;

// all constraints of a project (model/src/main/{constraints.ocl, ecore, instances, pre-instances})
Path project = Path.of(".");
BatchValidationResult result =
    MultiModelOclEngine.forProject(project).evaluateFile(ConstraintFiles.projectConstraints(project));

System.out.println("Satisfied: " + result.getSatisfiedConstraints().size());
System.out.println("Violated:  " + result.getViolatedConstraints().size());
```

`MultiModelOclEngine` creates engines for files (`forFiles(ecores, xmis)`, with a pre-state
`forFiles(ecores, xmis, preXmis)`), a project (`forProject`) or an in-memory `ModelAccess`
(`forModel(model)`, `forModel(model, preState)`), each evaluating single constraints
(`evaluate`), lists (`evaluateAll`) and `.ocl` files (`evaluateFile`).

For the architecture, see [ARCHITECTURE.md](ARCHITECTURE.md).

## License

This project is licensed under the Eclipse Public License 2.0 — see [LICENSE](LICENSE).
See [NOTICE](NOTICE) for third-party licenses.

## Acknowledgments

- Grammar derived from the DeepOCL implementation by Ralph Gerbig and Arne Lange (University of Mannheim)
- OCL# semantics by Steinmann, Clarisó and Gogolla
