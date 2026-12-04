package tools.vitruv.multimodelocl.typechecker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EStructuralFeature;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.model.EcoreLookup;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.operations.OclOperation;
import tools.vitruv.multimodelocl.operations.OclOperations;
import tools.vitruv.multimodelocl.symboltable.AbstractPhaseVisitor;
import tools.vitruv.multimodelocl.symboltable.ContextTypes;
import tools.vitruv.multimodelocl.symboltable.Scope;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.Symbol;
import tools.vitruv.multimodelocl.symboltable.SymbolTable;
import tools.vitruv.multimodelocl.symboltable.TypeExpressionResolver;
import tools.vitruv.multimodelocl.symboltable.VariableSymbol;
import tools.vitruv.multimodelocl.types.Type;
import tools.vitruv.multimodelocl.types.TypeResolver;

/**
 * Phase 2 visitor that performs static type checking on OCL expressions.
 *
 * <p>This visitor implements the <b>type checking phase</b> of the MultiModelOCL compiler pipeline,
 * operating after symbol table construction (Phase 1) and before evaluation (Phase 3). It validates
 * type rules, ensures type safety, and annotates the parse tree with type information.
 *
 * <h2>Core Responsibilities</h2>
 *
 * <ul>
 *   <li><b>Type inference:</b> Determines the type of each expression in the parse tree
 *   <li><b>Type checking:</b> Validates that operations are applied to compatible types
 *   <li><b>Type annotation:</b> Stores computed types in {@code nodeTypes} for use by the evaluator
 *   <li><b>Error reporting:</b> Collects type errors with source location information
 *   <li><b>Scope management:</b> Handles variable scoping for let-expressions and iterators
 * </ul>
 *
 * <h2>Architecture</h2>
 *
 * <p>The type checker uses a {@code receiverStack} to track receiver types during navigation chain
 * type checking. For example, in {@code person.company.employees}, the stack helps propagate types
 * through the chain:
 *
 * <ol>
 *   <li>Push {@code Person} type
 *   <li>Check {@code .company} → push {@code Company} type
 *   <li>Check {@code .employees} → push {@code Set(Employee)} type
 * </ol>
 *
 * <h2>Type System Features</h2>
 *
 * <ul>
 *   <li>"Everything is a collection" - singletons are {@code Collection(T,1,1)}
 *   <li><b>Collection types:</b> Set, Bag, Sequence, OrderedSet with element types
 *   <li><b>Primitive types:</b> Integer, String, Boolean, Real (Double)
 *   <li><b>Metaclass types:</b> Types representing EMF EClasses
 *   <li><b>Type conformance:</b> Subtype relationships and type compatibility checking
 *   <li><b>Implicit operations:</b> Implicit collect on collections during property access
 * </ul>
 *
 * <h2>Error Handling</h2>
 *
 * <p>Type errors are collected in the {@link ErrorCollector} with severity levels (ERROR, WARNING).
 * The visitor continues checking after errors to report multiple issues in one pass. Errors
 * include:
 *
 * <ul>
 *   <li>Type mismatches in operations (e.g., {@code 5 + "hello"})
 *   <li>Unknown properties or operations
 *   <li>Incompatible types in if-then-else branches
 *   <li>Invalid receiver types for operations
 *   <li>Variable redefinition in scopes
 * </ul>
 *
 * <h2>Usage in Pipeline</h2>
 *
 * <pre>{@code
 * SymbolTable symbolTable = symbolTableBuilder.build(parseTree);
 * TypeCheckVisitor typeChecker = new TypeCheckVisitor(
 *     symbolTable, metamodelWrapper, errorCollector);
 * typeChecker.setTokenStream(tokens);
 * typeChecker.visit(parseTree);
 *
 * if (!errorCollector.hasErrors()) {
 *     ParseTreeProperty<Type> nodeTypes = typeChecker.getNodeTypes();
 *     // Pass to evaluation phase
 * }
 * }</pre>
 *
 * @see Type The type system implementation
 * @see TypeResolver Helper class for binary operation type resolution
 * @see "EvaluationVisitor: Pass 3 visitor that uses the type information"
 */
public class TypeCheckVisitor extends AbstractPhaseVisitor<Type> {

  // ==================== Instance Fields ====================

  /**
   * Stack of receiver types for navigation chain type checking.
   *
   * <p>During navigation like {@code a.b.c()}, this stack tracks the type at each step:
   *
   * <ul>
   *   <li>Push type of {@code a}
   *   <li>Check {@code .b} using type from stack, push result type
   *   <li>Check {@code .c()} using type from stack
   * </ul>
   *
   * <p>This allows operation visitor methods to access their receiver type via {@code
   * receiverStack.peek()}.
   */
  private final Deque<Type> receiverStack = new ArrayDeque<>();

  /** The constraint block being checked; see {@link ConstraintSectionKind}. */
  private ConstraintSectionKind currentSection = ConstraintSectionKind.INV;

  /**
   * The {@code result} variable of the operation context being checked, or {@code null} if the
   * context is no operation with a return type. Only {@code post} blocks may use it.
   */
  private VariableSymbol currentResultSymbol;

  /**
   * Maps parse tree nodes to their computed types.
   *
   * <p>This property is populated during type checking and retrieved by {@link #getNodeTypes()} for
   * use in the evaluation phase. The evaluator uses these pre-computed types for type-dependent
   * operations.
   */
  private final ParseTreeProperty<Type> nodeTypes = new ParseTreeProperty<>();

  /** Resolves type expressions, reporting unresolvable ones and recording resolved node types. */
  private final TypeExpressionResolver typeExpressions =
      new TypeExpressionResolver(
          symbolTable,
          new TypeExpressionResolver.Listener() {
            @Override
            public Type unresolved(ParserRuleContext ctx, String message) {
              reportError(ctx, message);
              return Type.ERROR;
            }

            @Override
            public void resolved(ParserRuleContext ctx, Type type) {
              nodeTypes.put(ctx, type);
            }
          });

  /**
   * Error recovery over the raw token stream; without a token stream (see {@link #setTokenStream})
   * it reports nothing. Not final because {@link #setTokenStream} replaces it.
   */
  private SyntaxRecoveryReporter syntaxRecovery =
      new SyntaxRecoveryReporter(null, this::reportSpanError);

  /** Variables whose initializer is being checked; referencing them there is an error. */
  private final Map<VariableSymbol, Boolean> initializing = new IdentityHashMap<>();

  /** Type rules of {@code @pre} and the lifecycle predicates, see {@link LifecycleTyping}. */
  private final LifecycleTyping lifecycle = new LifecycleTyping(new TypingContext());

  /** Type rules of allInstances and the type operations, see {@link MetamodelOperationTyping}. */
  private final MetamodelOperationTyping metamodelOperations =
      new MetamodelOperationTyping(new TypingContext());

  /** Type rules of linguistic navigation (mirrors), see {@link MirrorOperationTyping}. */
  private final MirrorOperationTyping mirrors = new MirrorOperationTyping(new TypingContext());

  /** Type rules of the class operations (#34), see {@link ClassOperationTyping}. */
  private final ClassOperationTyping classOperations =
      new ClassOperationTyping(new TypingContext());

  /** Type rules of the String operations, see {@link StringOperationTyping}. */
  private final StringOperationTyping strings = new StringOperationTyping(new TypingContext());

  /** Type rules of the numeric operations, see {@link NumericOperationTyping}. */
  private final NumericOperationTyping numerics = new NumericOperationTyping(new TypingContext());

  /** Type rules of the collection operations, see {@link CollectionOperationTyping}. */
  private final CollectionOperationTyping collections =
      new CollectionOperationTyping(new TypingContext());

  /** Type rules of the iterator operations, see {@link IteratorOperationTyping}. */
  private final IteratorOperationTyping iterators =
      new IteratorOperationTyping(new TypingContext());

  /**
   * Scope annotator for retrieving scopes created in Pass 1.
   *
   * <p>Pass 1 (SymbolTableBuilder) annotates parse tree nodes with their scopes. Pass 2 (this
   * visitor) retrieves these annotations to enter the correct scopes.
   */
  private final ScopeAnnotator scopeAnnotator;

  // ==================== Constructor ====================

  /**
   * Constructs a TypeCheckVisitor for Phase 2 of the compilation pipeline.
   *
   * @param st The symbol table containing variable and type definitions from Phase 1
   * @param wrapper The metamodel wrapper providing access to ECore metamodel information
   * @param errors The error collector for reporting type errors
   * @param scopeAnnotator The scope annotator containing scope annotations from Phase 1
   */
  public TypeCheckVisitor(
      SymbolTable st, ModelAccess wrapper, ErrorCollector errors, ScopeAnnotator scopeAnnotator) {
    super(st, wrapper, errors);
    this.scopeAnnotator = scopeAnnotator;
  }

  // ==================== Error Reporting ====================

  /**
   * Handles undefined symbol errors.
   *
   * <p>Currently throws {@link UnsupportedOperationException} - should be implemented to report
   * errors properly.
   *
   * @param name The undefined symbol name
   * @param ctx The parse tree context where the error occurred
   */
  /* OCL keywords that look like variable names and are commonly mistyped. */
  private static final java.util.List<String> KEYWORD_LIKE_NAMES =
      java.util.List.of("self", "true", "false");

  // ==================== String Constants ====================

  private static final String PHASE_TAG = "type-checker";
  static final String ERR_NO_SCOPE = "Internal error: No scope annotation from Pass 1";
  private static final String ERR_TYPE_MISMATCH_PREFIX = "Type mismatch: cannot apply '";
  private static final String ERR_TO = "' to ";
  static final String ERR_DID_YOU_MEAN = "' — did you mean '";
  private static final String AND_SEPARATOR = " and ";
  private static final String ERR_ORDERING_TYPES =
      "Ordering comparison requires numeric or String types, got: ";
  private static final String ERR_BRANCH_TYPES = "Incompatible branch types: ";
  static final String ERR_UNKNOWN_OP = "Unknown operation '";
  static final String ERR_OP_DOES_NOT_EXIST = "' — this operation does not exist";

  @Override
  protected String phaseTag() {
    return PHASE_TAG;
  }

  @Override
  protected void handleUndefinedSymbol(String name, ParserRuleContext ctx) {
    // Check against keyword-like names (self, null, true, false)
    String closeKeyword = SuggestionProvider.closeMatch(name, KEYWORD_LIKE_NAMES);
    String message;
    String suggestion;
    if (closeKeyword != null) {
      message = "Undefined variable '" + name + ERR_DID_YOU_MEAN + closeKeyword + "'?";
      suggestion = closeKeyword;
    } else {
      message = "Undefined variable: " + name;
      suggestion = null;
    }

    reportError(ctx.getStart(), message, suggestion);
  }

  // ==================== Context Declaration ====================

  /**
   * Type checks the top-level context declaration.
   *
   * <p>Processes all classifier contexts (e.g., {@code context Person}, {@code context Company})
   * and returns the type of the last one.
   *
   * @param ctx The context declaration node
   * @return The type of the last classifier context
   */
  @Override
  public Type visitContextDeclCS(MultiModelOCLParser.ContextDeclCSContext ctx) {
    Type lastType = Type.ERROR;

    for (MultiModelOCLParser.ClassifierContextCSContext classifierCtx : ctx.classifierContextCS()) {
      lastType = visit(classifierCtx);
    }

    nodeTypes.put(ctx, lastType);
    return lastType;
  }

  /**
   * Type checks a classifier context declaration.
   *
   * <p>Enters the scope created by Pass 1 (SymbolTableBuilder) which already contains the 'self'
   * variable.
   *
   * @param ctx The classifier context node
   * @return The context type (metaclass type)
   */
  @Override
  public Type visitClassifierContextCS(MultiModelOCLParser.ClassifierContextCSContext ctx) {
    // Resolve context type (qualified or unqualified)
    Type contextType;
    if (ctx.contextTypeListCS() != null) {
      // Context list {A, B} (#34); Pass 1 reported its problems
      contextType = ContextTypes.resolve(ctx, symbolTable).type();
    } else if (ctx.metamodel != null && ctx.className != null) {
      // Qualified: metamodel::ClassName
      String qualifiedName = ctx.metamodel.getText() + "::" + ctx.className.getText();
      contextType = symbolTable.lookupType(qualifiedName);
    } else if (ctx.contextName != null) {
      // Unqualified: ClassName
      contextType = symbolTable.lookupType(ctx.contextName.getText());
    } else {
      reportError(ctx, "Invalid context declaration");
      return Type.ERROR;
    }

    if (contextType == null || contextType.isEnumType()) {
      return Type.ERROR; // Pass 1 already reported a precise error for this token
    }

    nodeTypes.put(ctx, contextType);

    // Enter scope created by Pass 1 - scope already contains 'self' variable
    Scope contextScope = scopeAnnotator.getScope(ctx);
    if (contextScope == null) {
      return Type.ERROR; // Pass 1 failed for this context — bail out silently
    }

    symbolTable.enterScope(contextScope);
    currentResultSymbol = ctx.returnType != null ? contextScope.resolveVariable("result") : null;

    try {
      checkBlockKindsMatchContext(ctx);
      // Type-check all invariants
      for (MultiModelOCLParser.InvCSContext inv : ctx.invCS()) {
        visit(inv);
      }
      for (MultiModelOCLParser.PreCSContext pre : ctx.preCS()) {
        visit(pre);
      }
      for (MultiModelOCLParser.PostCSContext post : ctx.postCS()) {
        visit(post);
      }
      return contextType;
    } finally {
      currentResultSymbol = null;
      symbolTable.exitScope();
    }
  }

  /**
   * As in OCL, invariants constrain a classifier and pre- and postconditions an operation: {@code
   * context C inv: ...} and {@code context C::op(p: T): R pre: ... post: ...}.
   */
  private void checkBlockKindsMatchContext(MultiModelOCLParser.ClassifierContextCSContext ctx) {
    if (ctx.operationName == null) {
      for (MultiModelOCLParser.PreCSContext pre : ctx.preCS()) {
        reportError(
            pre.getStart(),
            "'pre' is only valid in an operation context, e.g. 'context "
                + contextLabel(ctx)
                + "::op() pre: ...'");
      }
      for (MultiModelOCLParser.PostCSContext post : ctx.postCS()) {
        reportError(
            post.getStart(),
            "'post' is only valid in an operation context, e.g. 'context "
                + contextLabel(ctx)
                + "::op() post: ...'");
      }
    } else {
      for (MultiModelOCLParser.InvCSContext inv : ctx.invCS()) {
        reportError(
            inv.getStart(),
            "An operation context has no invariants; declare them on the class, e.g. 'context "
                + contextLabel(ctx)
                + " inv: ...'");
      }
    }
  }

  /** The context class as written, e.g. {@code spaceMission::Spacecraft}. */
  private static String contextLabel(MultiModelOCLParser.ClassifierContextCSContext ctx) {
    if (ctx.metamodel != null && ctx.className != null) {
      return ctx.metamodel.getText() + "::" + ctx.className.getText();
    }
    return ctx.contextName != null ? ctx.contextName.getText() : "C";
  }

  /**
   * Type checks an invariant constraint.
   *
   * <p>Invariants must evaluate to Boolean type. This method checks all specification expressions
   * and validates that they are conformant to Boolean.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * inv: self.age >= 0        // Must be Boolean
   * inv: self.name.size() > 0 // Must be Boolean
   * }</pre>
   *
   * @param ctx The invariant node
   * @return Type.BOOLEAN if valid, Type.ERROR otherwise
   */
  @Override
  public Type visitInvCS(MultiModelOCLParser.InvCSContext ctx) {
    currentSection = ConstraintSectionKind.INV;
    return checkConstraintBody(ctx, ctx.annotationCS(), ctx.specificationCS(), "Invariant");
  }

  /**
   * Type checks a precondition constraint. Preconditions must evaluate to Boolean, exactly like
   * {@link #visitInvCS}.
   *
   * @param ctx The precondition node
   * @return Type.BOOLEAN if valid, Type.ERROR otherwise
   */
  @Override
  public Type visitPreCS(MultiModelOCLParser.PreCSContext ctx) {
    currentSection = ConstraintSectionKind.PRE;
    return checkConstraintBody(ctx, ctx.annotationCS(), ctx.specificationCS(), "Precondition");
  }

  /**
   * Type checks a postcondition constraint. Postconditions must evaluate to Boolean, exactly like
   * {@link #visitInvCS}. {@code @pre}, {@code result} and {@code oclIsNew()} are only valid here
   * (see {@link #currentSection}).
   *
   * @param ctx The postcondition node
   * @return Type.BOOLEAN if valid, Type.ERROR otherwise
   */
  @Override
  public Type visitPostCS(MultiModelOCLParser.PostCSContext ctx) {
    currentSection = ConstraintSectionKind.POST;
    return checkConstraintBody(ctx, ctx.annotationCS(), ctx.specificationCS(), "Postcondition");
  }

  /**
   * Shared body of {@link #visitInvCS}/{@link #visitPreCS}/{@link #visitPostCS}: validates
   * {@code @severity}/{@code @message} annotation cardinality, then checks that every specification
   * expression is Boolean-conformant.
   *
   * @param ctx the constraint node (inv/pre/post), used for error positions and the nodeTypes key
   * @param annotationCtxs the constraint's {@code @severity}/{@code @message} annotations
   * @param specs the constraint's specification expressions
   * @param kindLabel human-readable label for error messages ("Invariant"/"Precondition"/
   *     "Postcondition")
   * @return Type.BOOLEAN if valid, Type.ERROR otherwise
   */
  @SuppressWarnings("java:S3776")
  private Type checkConstraintBody(
      ParserRuleContext ctx,
      List<MultiModelOCLParser.AnnotationCSContext> annotationCtxs,
      List<MultiModelOCLParser.SpecificationCSContext> specs,
      String kindLabel) {
    // Check for duplicate @severity / @message annotations
    long severityCount =
        annotationCtxs.stream()
            .filter(a -> a instanceof MultiModelOCLParser.SeverityAnnotationContext)
            .count();
    long messageCount =
        annotationCtxs.stream()
            .filter(a -> a instanceof MultiModelOCLParser.MessageAnnotationContext)
            .count();
    if (severityCount > 1) {
      reportError(ctx, "@severity may only appear once per constraint");
    }
    if (messageCount > 1) {
      reportError(ctx, "@message may only appear once per constraint");
    }
    // Validate annotations before type-checking the body
    for (MultiModelOCLParser.AnnotationCSContext ann : annotationCtxs) {
      visit(ann);
    }

    Type resultType = Type.BOOLEAN;

    for (MultiModelOCLParser.SpecificationCSContext spec : specs) {
      int errorsBefore = errors.getErrors().size();
      Type specType = visit(spec);
      boolean newErrorsInSpec = errors.getErrors().size() > errorsBefore;

      // If the spec already has errors, an error node, or produced new errors, skip further checks.
      if (specType.equals(Type.ERROR)
          || SyntaxRecoveryReporter.hasErrorNode(spec)
          || newErrorsInSpec) {
        // skip — would only produce misleading follow-up diagnostics
      } else if (syntaxRecovery.reportMissingOperandAfter(spec)) {
        // Spec was cut short by a missing operand (operator token follows immediately)
        resultType = Type.ERROR;
      } else if (syntaxRecovery.reportMissingOperatorBetweenExpressions(spec)) {
        // Forgotten logical operator between two expressions
        resultType = Type.ERROR;
      } else {
        // Check Boolean conformance (Boolean, !Boolean!, ?Boolean? — an empty result holds —
        // and collections of Boolean)
        Type checkType =
            specType.isSingleton() || specType.isOptional() || specType.isCollection()
                ? specType.getElementType()
                : specType;
        if (!checkType.isConformantTo(Type.BOOLEAN)) {
          reportError(ctx, kindLabel + " must be Boolean, got " + specType);
          resultType = Type.ERROR;
        }
      }
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  // ==================== Annotations ====================

  private static final java.util.Set<String> VALID_SEVERITIES =
      java.util.Set.of("CRITICAL", "WARNING", "MAJOR", "MINOR", "INFO");

  @Override
  public Type visitSeverityAnnotation(MultiModelOCLParser.SeverityAnnotationContext ctx) {
    String val = ctx.severityValue.getText();
    if (!VALID_SEVERITIES.contains(val)) {
      reportError(
          ctx,
          "Unknown severity level '"
              + val
              + "'. Valid values: CRITICAL, WARNING, MAJOR, MINOR, INFO");
    }
    return Type.BOOLEAN;
  }

  @Override
  public Type visitMessageAnnotation(MultiModelOCLParser.MessageAnnotationContext ctx) {
    return Type.BOOLEAN;
  }

  // ==================== Type Expressions ====================

  /**
   * Resolves a type expression, see {@link TypeExpressionResolver#resolve}.
   *
   * @param ctx The type expression node
   * @return The resolved type, or {@link Type#ERROR} after reporting why it is unresolvable
   */
  @Override
  public Type visitTypeExpCS(MultiModelOCLParser.TypeExpCSContext ctx) {
    return typeExpressions.resolve(ctx);
  }

  /**
   * Resolves a type literal (primitive or collection type), see {@link
   * TypeExpressionResolver#resolveLiteral}.
   *
   * @param ctx The type literal node
   * @return The resolved type, or {@link Type#ERROR} after reporting why it is unresolvable
   */
  @Override
  public Type visitTypeLiteralCS(MultiModelOCLParser.TypeLiteralCSContext ctx) {
    return typeExpressions.resolveLiteral(ctx);
  }

  /**
   * Resolves a collection type such as {@code Set(Integer)}, see {@link
   * TypeExpressionResolver#resolveCollection}.
   *
   * @param ctx The collection type node
   * @return The collection type, or {@link Type#ERROR} if its element type is unresolvable
   */
  @Override
  public Type visitCollectionTypeCS(MultiModelOCLParser.CollectionTypeCSContext ctx) {
    return typeExpressions.resolveCollection(ctx);
  }

  /**
   * Handles collection type identifiers (lexical tokens).
   *
   * <p>Not used for actual type construction - the enclosing collection type handles that.
   *
   * @param ctx The collection type identifier node
   * @return Type.ANY (placeholder)
   */
  @Override
  public Type visitCollectionTypeIdentifier(
      MultiModelOCLParser.CollectionTypeIdentifierContext ctx) {
    return Type.ANY; // Placeholder, not used
  }

  /**
   * Resolves a primitive type keyword, see {@link TypeExpressionResolver#resolvePrimitive}.
   *
   * @param ctx The primitive type node
   * @return The corresponding primitive type
   */
  @Override
  public Type visitPrimitiveTypeCS(MultiModelOCLParser.PrimitiveTypeCSContext ctx) {
    return typeExpressions.resolvePrimitive(ctx);
  }

  /**
   * Resolves a qualified or unqualified type name, see {@link TypeExpressionResolver#resolveName}.
   *
   * @param ctx The type name expression node
   * @return The resolved type, or {@link Type#ERROR} after reporting an unknown type
   */
  @Override
  public Type visitTypeNameExpCS(MultiModelOCLParser.TypeNameExpCSContext ctx) {
    return typeExpressions.resolveName(ctx);
  }

  // ==================== Specifications & Expressions ====================

  /**
   * Type checks a specification (OCL constraint body).
   *
   * <p>Evaluates all expressions in sequence and returns the type of the last one.
   *
   * @param ctx The specification node
   * @return The type of the last expression
   */
  @Override
  public Type visitSpecificationCS(MultiModelOCLParser.SpecificationCSContext ctx) {
    if (ctx.expCS().isEmpty()) {
      reportError(ctx, "Empty specification");
      return Type.ERROR;
    }

    // Multiple expCS children means expressions were written without an operator between them.
    // e.g.  self.a == "x"  persons::Person.allInstances().exists(...)
    // Report on the second (unexpected) expression's first token.
    if (ctx.expCS().size() > 1) {
      for (int i = 1; i < ctx.expCS().size(); i++) {
        org.antlr.v4.runtime.Token bad = ctx.expCS().get(i).getStart();
        reportError(
            bad,
            "Missing logical operator before this expression — did you mean 'and', 'or', or"
                + " 'implies'?");
      }
      return Type.ERROR;
    }

    Type resultType = null;
    boolean hasError = false;
    for (MultiModelOCLParser.ExpCSContext exp : ctx.expCS()) {
      Type t = visit(exp);
      if (t != null && t.equals(Type.ERROR)) {
        hasError = true;
      }
      resultType = t;
    }

    if (hasError) {
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }
    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Delegates expression type checking to infixed expression.
   *
   * @param ctx The expression node
   * @return The expression type
   */
  @Override
  public Type visitExpCS(MultiModelOCLParser.ExpCSContext ctx) {
    return visit(ctx.infixedExpCS());
  }

  // ==================== Comparison Operations ====================

  /* Reports a type error spanning the full binary expression [left..right]. */
  private void addBinaryTypeError(
      org.antlr.v4.runtime.ParserRuleContext left,
      org.antlr.v4.runtime.ParserRuleContext right,
      String message) {
    org.antlr.v4.runtime.Token s = left.getStart();
    org.antlr.v4.runtime.Token e = right.getStop() != null ? right.getStop() : left.getStop();
    int endLine = e != null ? e.getLine() : s.getLine();
    int endCol =
        e != null
            ? e.getCharPositionInLine() + e.getText().length()
            : s.getCharPositionInLine() + s.getText().length();
    reportSpanError(s, endLine, endCol, message);
  }

  /**
   * Checks that both operands of a binary comparison are present and parse-error free. If not,
   * reports the error on the operator token itself (e.g. the {@code ==} sign) and returns {@code
   * false} so the caller can bail out early with {@code Type.ERROR}.
   */
  private boolean checkBinaryOperands(
      org.antlr.v4.runtime.ParserRuleContext left,
      org.antlr.v4.runtime.Token op,
      org.antlr.v4.runtime.ParserRuleContext right) {
    boolean leftBad = left == null || SyntaxRecoveryReporter.hasErrorNode(left);
    boolean rightBad = right == null || SyntaxRecoveryReporter.hasErrorNode(right);
    if (!leftBad && !rightBad) {
      return true; // both OK
    }
    String side;
    if (leftBad && rightBad) {
      side = "both operands are";
    } else if (leftBad) {
      side = "left-hand operand is";
    } else {
      side = "right-hand operand is";
    }

    reportError(
        op,
        "Missing or invalid operand for '" + op.getText() + "' — " + side + " missing or invalid");
    return false;
  }

  /**
   * Type checks equality comparison ({@code ==}); see {@link #typeEquality}.
   *
   * @param ctx The equality comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be compared
   */
  @Override
  public Type visitEqualityComparison(MultiModelOCLParser.EqualityComparisonContext ctx) {
    return typeEquality(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Type checks inequality comparison ({@code !=}); see {@link #typeEquality}.
   *
   * @param ctx The inequality comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be compared
   */
  @Override
  public Type visitInequalityComparison(MultiModelOCLParser.InequalityComparisonContext ctx) {
    return typeEquality(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Shared type check of {@code ==} and {@code !=}: both operands must be single values (the
   * evaluator compares single values only and fails at runtime for collections) of comparable types
   * (see {@link ComparabilityRules#areComparable}).
   */
  private Type typeEquality(
      MultiModelOCLParser.InfixedExpCSContext ctx,
      MultiModelOCLParser.InfixedExpCSContext left,
      org.antlr.v4.runtime.Token op,
      MultiModelOCLParser.InfixedExpCSContext right) {
    if (!checkBinaryOperands(left, op, right)) {
      return Type.ERROR;
    }
    Type leftType = visit(left);
    Type rightType = visit(right);
    Type resultType = Type.BOOLEAN;

    if (ComparabilityRules.isMultiValued(leftType) || ComparabilityRules.isMultiValued(rightType)) {
      addBinaryTypeError(
          left,
          right,
          "Equality requires single values, not collections: "
              + leftType
              + AND_SEPARATOR
              + rightType);
      resultType = Type.ERROR;
    } else if (!ComparabilityRules.areComparable(leftType, rightType)) {
      addBinaryTypeError(
          left,
          right,
          "Cannot compare incompatible types: " + leftType + AND_SEPARATOR + rightType);
      resultType = Type.ERROR;
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Reports an unsupported two-character operator sequence.
   *
   * <p>Users sometimes write operators from other OCL dialects or from general programming
   * languages that MultiModelOCL does not support as a single operator:
   *
   * <ul>
   *   <li>{@code <>} — OCL standard inequality; use {@code !=} instead
   *   <li>{@code ><} — invalid; use {@code !=}, {@code >}, or {@code <}
   *   <li>{@code +-} — invalid; use {@code +} or {@code -} separately
   *   <li>{@code -+} — invalid; use {@code +} or {@code -} separately
   * </ul>
   *
   * <p>The operands are still visited so that further errors in them are reported, but the result
   * type is {@code ERROR} so nothing cascades to the surrounding expression.
   *
   * @param ctx the invalid binary operator node
   * @return {@code Type.ERROR}
   */
  @Override
  public Type visitInvalidBinaryOp(MultiModelOCLParser.InvalidBinaryOpContext ctx) {
    // Visit operands so their own errors are reported
    visit(ctx.left);
    visit(ctx.right);

    String op = ctx.op.getText();
    reportError(ctx.op, "Invalid operator `" + op + "`" + invalidOperatorHint(op));

    nodeTypes.put(ctx, Type.ERROR);
    return Type.ERROR;
  }

  /** A hint on what the invalid operator {@code op} was probably meant to be, or "". */
  private static String invalidOperatorHint(String op) {
    return switch (op) {
      case "<>" -> " — did you mean `!=`? (OCL standard `<>` is not supported)";
      case "><" -> " — did you mean `!=` or a comparison?";
      case "+-" -> " — use `+` or `-` as separate operators";
      case "-+" -> " — use `-` or `+` as separate operators";
      default -> "";
    };
  }

  @Override
  public Type visitSingleEqualsOp(MultiModelOCLParser.SingleEqualsOpContext ctx) {
    visit(ctx.left);
    visit(ctx.right);
    // Point at the '=' sign: it sits right after the left operand's last token.
    // We approximate its position from the token stream.
    org.antlr.v4.runtime.Token eq = ctx.getStart(); // fallback
    // Walk children to find the '=' terminal
    for (int i = 0; i < ctx.getChildCount(); i++) {
      org.antlr.v4.runtime.tree.ParseTree child = ctx.getChild(i);
      if (child instanceof org.antlr.v4.runtime.tree.TerminalNode tn) {
        org.antlr.v4.runtime.Token t = tn.getSymbol();
        if ("=".equals(t.getText())) {
          eq = t;
          break;
        }
      }
    }
    reportSpanError(
        eq,
        eq.getLine(),
        eq.getCharPositionInLine() + 1,
        "Use '==' for equality comparison, not '='",
        "==");
    nodeTypes.put(ctx, Type.ERROR);
    return Type.ERROR;
  }

  @Override
  public Type visitMultiEqualsOp(MultiModelOCLParser.MultiEqualsOpContext ctx) {
    visit(ctx.left);
    visit(ctx.right);
    reportError(ctx.op, "Invalid operator '" + ctx.op.getText() + "' — did you mean '=='?", "==");
    nodeTypes.put(ctx, Type.ERROR);
    return Type.ERROR;
  }

  /**
   * Type checks less-than comparison ({@code &lt;}); see {@link #typeOrdering}.
   *
   * @param ctx The less-than comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be ordered
   */
  @Override
  public Type visitLessThanComparison(MultiModelOCLParser.LessThanComparisonContext ctx) {
    return typeOrdering(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Type checks less-than-or-equal comparison ({@code &lt;=}); see {@link #typeOrdering}.
   *
   * @param ctx The less-than-or-equal comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be ordered
   */
  @Override
  public Type visitLessThanOrEqualComparison(
      MultiModelOCLParser.LessThanOrEqualComparisonContext ctx) {
    return typeOrdering(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Type checks greater-than comparison ({@code &gt;}); see {@link #typeOrdering}.
   *
   * @param ctx The greater-than comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be ordered
   */
  @Override
  public Type visitGreaterThanComparison(MultiModelOCLParser.GreaterThanComparisonContext ctx) {
    return typeOrdering(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Type checks greater-than-or-equal comparison ({@code &gt;=}); see {@link #typeOrdering}.
   *
   * @param ctx The greater-than-or-equal comparison node
   * @return {@code Type.BOOLEAN}, or {@code Type.ERROR} if the operands cannot be ordered
   */
  @Override
  public Type visitGreaterThanOrEqualComparison(
      MultiModelOCLParser.GreaterThanOrEqualComparisonContext ctx) {
    return typeOrdering(ctx, ctx.left, ctx.op, ctx.right);
  }

  /**
   * Shared type check of the ordering comparisons {@code <}, {@code <=}, {@code >} and {@code >=}:
   * the operands must be orderable (see {@link ComparabilityRules#areOrderable}).
   */
  private Type typeOrdering(
      MultiModelOCLParser.InfixedExpCSContext ctx,
      MultiModelOCLParser.InfixedExpCSContext left,
      org.antlr.v4.runtime.Token op,
      MultiModelOCLParser.InfixedExpCSContext right) {
    if (!checkBinaryOperands(left, op, right)) {
      return Type.ERROR;
    }
    Type leftType = visit(left);
    Type rightType = visit(right);
    Type resultType = liftOptional(Type.BOOLEAN, leftType, rightType);
    if (!ComparabilityRules.areOrderable(leftType, rightType)) {
      addBinaryTypeError(left, right, ERR_ORDERING_TYPES + leftType + AND_SEPARATOR + rightType);
      resultType = Type.ERROR;
    }
    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  // ==================== Arithmetic Operations ====================

  /**
   * Type checks multiplicative operations (* and /).
   *
   * <p>Uses {@link TypeResolver#resolveBinaryOp} to determine result type based on operand types.
   *
   * <p><b>Examples:</b>
   *
   * <ul>
   *   <li>{@code 6 * 7} → Integer
   *   <li>{@code 10 / 2} → Integer
   * </ul>
   *
   * @param ctx The multiplicative operation node
   * @return The result type (typically Integer)
   */
  @Override
  public Type visitMultiplicative(MultiModelOCLParser.MultiplicativeContext ctx) {
    Type leftType = visit(ctx.left);
    Type rightType = visit(ctx.right);

    String operator = ctx.op.getText();
    Type resultType =
        liftOptional(
            TypeResolver.resolveBinaryOp(operator, leftType, rightType), leftType, rightType);

    if (resultType == Type.ERROR && leftType != Type.ERROR && rightType != Type.ERROR) {
      reportError(
          ctx, ERR_TYPE_MISMATCH_PREFIX + operator + ERR_TO + leftType + AND_SEPARATOR + rightType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks additive operations (+ and -).
   *
   * <p>Uses {@link TypeResolver#resolveBinaryOp} to determine result type.
   *
   * <p><b>Examples:</b>
   *
   * <ul>
   *   <li>{@code 3 + 4} → Integer
   *   <li>{@code 10 - 3} → Integer
   * </ul>
   *
   * @param ctx The additive operation node
   * @return The result type (typically Integer)
   */
  @Override
  public Type visitAdditive(MultiModelOCLParser.AdditiveContext ctx) {
    Type leftType = visit(ctx.left);
    Type rightType = visit(ctx.right);

    String operator = ctx.op.getText();
    Type resultType =
        liftOptional(
            TypeResolver.resolveBinaryOp(operator, leftType, rightType), leftType, rightType);

    if (resultType == Type.ERROR && leftType != Type.ERROR && rightType != Type.ERROR) {
      reportError(
          ctx, ERR_TYPE_MISMATCH_PREFIX + operator + ERR_TO + leftType + AND_SEPARATOR + rightType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  // ==================== Logical Operations ====================

  /**
   * Type checks logical AND operation.
   *
   * <p>Uses {@link TypeResolver#resolveBinaryOp} to validate Boolean operands and return Boolean
   * result.
   *
   * <p><b>Example:</b> {@code true and false} → Boolean
   *
   * @param ctx The logical AND operation node
   * @return Type.BOOLEAN if operands are Boolean, Type.ERROR otherwise
   */
  @Override
  public Type visitLogicalAnd(MultiModelOCLParser.LogicalAndContext ctx) {
    Type leftType = visit(ctx.left);
    Type rightType = visit(ctx.right);

    String operator = "and";
    Type resultType =
        liftOptional(
            TypeResolver.resolveBinaryOp(operator, leftType, rightType), leftType, rightType);

    if (resultType == Type.ERROR && leftType != Type.ERROR && rightType != Type.ERROR) {
      reportError(
          ctx, ERR_TYPE_MISMATCH_PREFIX + operator + ERR_TO + leftType + AND_SEPARATOR + rightType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks logical OR operation.
   *
   * <p>Uses {@link TypeResolver#resolveBinaryOp} to validate Boolean operands and return Boolean
   * result.
   *
   * <p><b>Example:</b> {@code true or false} → Boolean
   *
   * @param ctx The logical OR operation node
   * @return Type.BOOLEAN if operands are Boolean, Type.ERROR otherwise
   */
  @Override
  public Type visitLogicalOr(MultiModelOCLParser.LogicalOrContext ctx) {
    Type leftType = visit(ctx.left);
    Type rightType = visit(ctx.right);

    String operator = "or";
    Type resultType =
        liftOptional(
            TypeResolver.resolveBinaryOp(operator, leftType, rightType), leftType, rightType);

    if (resultType == Type.ERROR && leftType != Type.ERROR && rightType != Type.ERROR) {
      reportError(
          ctx, ERR_TYPE_MISMATCH_PREFIX + operator + ERR_TO + leftType + AND_SEPARATOR + rightType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks logical XOR operation.
   *
   * <p>Uses {@link TypeResolver#resolveBinaryOp} to validate Boolean operands and return Boolean
   * result.
   *
   * <p><b>Example:</b> {@code true xor true} → Boolean
   *
   * @param ctx The logical XOR operation node
   * @return Type.BOOLEAN if operands are Boolean, Type.ERROR otherwise
   */
  @Override
  public Type visitLogicalXor(MultiModelOCLParser.LogicalXorContext ctx) {
    Type leftType = visit(ctx.left);
    Type rightType = visit(ctx.right);

    String operator = "xor";
    Type resultType =
        liftOptional(
            TypeResolver.resolveBinaryOp(operator, leftType, rightType), leftType, rightType);

    if (resultType == Type.ERROR && leftType != Type.ERROR && rightType != Type.ERROR) {
      reportError(
          ctx, ERR_TYPE_MISMATCH_PREFIX + operator + ERR_TO + leftType + AND_SEPARATOR + rightType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks the implication operation (implies).
   *
   * <p>Both operands must be Boolean. Returns Boolean.
   *
   * <p><b>Example:</b> {@code age >= 18 implies canVote == true} → Boolean
   *
   * @param ctx The implication operation node
   * @return Type.BOOLEAN if both operands are Boolean
   */
  @Override
  public Type visitImplication(MultiModelOCLParser.ImplicationContext ctx) {
    int errsBefore = errors.getErrors().size();
    Type leftType = visit(ctx.left);
    int errsAfterLeft = errors.getErrors().size();
    Type rightType = visit(ctx.right);
    int errsAfterRight = errors.getErrors().size();

    boolean leftFailed =
        leftType == Type.ERROR
            || SyntaxRecoveryReporter.hasErrorNode(ctx.left)
            || errsAfterLeft > errsBefore;
    boolean rightFailed =
        rightType == Type.ERROR
            || SyntaxRecoveryReporter.hasErrorNode(ctx.right)
            || errsAfterRight > errsAfterLeft;

    // Swallow cascade when the root cause was already reported in either operand.
    if (leftFailed || rightFailed) {
      nodeTypes.put(ctx, Type.BOOLEAN);
      return Type.BOOLEAN;
    }

    if (!TypeResolver.unwrapToScalar(leftType).isConformantTo(Type.BOOLEAN)) {
      org.antlr.v4.runtime.Token ls = ctx.left.getStart();
      reportError(ls, "Left operand of 'implies' must be Boolean, got " + leftType);
    }

    if (!TypeResolver.unwrapToScalar(rightType).isConformantTo(Type.BOOLEAN)) {
      org.antlr.v4.runtime.Token rs = ctx.right.getStart();
      reportError(rs, "Right operand of 'implies' must be Boolean, got " + rightType);
    }

    Type resultType = liftOptional(Type.BOOLEAN, leftType, rightType);
    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * The result type of a binary operator over single values (OCL♯, Fig. 3: {@code τ^[l₁·l₂, 1]}):
   * optional ({@code ¿τ?}) as soon as one operand is optional, since "no value" propagates.
   */
  private static Type liftOptional(Type resultType, Type leftType, Type rightType) {
    if (resultType == Type.ERROR || resultType.isCollection() || resultType.isOptional()) {
      return resultType;
    }
    return leftType.isOptional() || rightType.isOptional()
        ? Type.optional(TypeResolver.unwrapToScalar(resultType))
        : resultType;
  }

  // ==================== Unary Operations & Navigation ====================

  /**
   * Visits a primary expression with navigation (`primaryWithNav`) in the AST.
   *
   * <p>This method performs type checking for a primary expression that may be followed by a chain
   * of navigation operations (e.g., property or association accesses).
   *
   * @param ctx the context of the primary expression with navigation in the AST
   * @return the resulting type of the expression after applying the navigation chain; {@link
   *     Type#ERROR} if the base expression has no type
   */
  @Override
  public Type visitPrimaryWithNav(MultiModelOCLParser.PrimaryWithNavContext ctx) {
    // Get base type from primary expression
    Type currentType = visit(ctx.base);

    if (currentType == null) {
      reportError(ctx, "Base expression has no type");
      return Type.ERROR;
    }

    // Process navigation chain using receiverStack
    List<MultiModelOCLParser.NavigationChainCSContext> navChain = ctx.navigationChainCS();
    receiverStack.push(currentType);
    for (MultiModelOCLParser.NavigationChainCSContext nav : navChain) {
      Type resultType = visit(nav);
      receiverStack.pop();
      receiverStack.push(resultType);
      currentType = resultType;
    }
    if (!navChain.isEmpty()) {
      receiverStack.pop();
    }

    nodeTypes.put(ctx, currentType);
    return currentType;
  }

  /**
   * Visits a unary minus ({@code -}) node in the AST.
   *
   * <p>Accepts any numeric base type: {@link Type#INTEGER}, {@link Type#FLOAT}, or {@link
   * Type#DOUBLE}. The result type equals the operand type (i.e., {@code -3.14f} stays FLOAT).
   *
   * <p>Supports singleton and collection receivers via one level of unwrapping.
   *
   * @param ctx the context of the unary minus node in the AST
   * @return the type of the operand if valid; otherwise {@link Type#ERROR}
   */
  @Override
  public Type visitUnaryMinus(MultiModelOCLParser.UnaryMinusContext ctx) {
    Type operandType = visit(ctx.operand);

    // Unwrap ¡T! and ¿T? (an empty operand gives an empty result), not collections
    Type baseType = TypeResolver.unwrapToScalar(operandType);

    if (baseType.isCollection()) {
      reportError(ctx, "Unary minus requires numeric type, got " + operandType);
      return Type.ERROR;
    }

    if (!TypeResolver.isNumeric(baseType) && baseType != Type.ERROR) {
      reportError(ctx, "Unary minus requires numeric type, got " + operandType);
      return Type.ERROR;
    }

    nodeTypes.put(ctx, operandType);
    return operandType;
  }

  /**
   * Visits a logical NOT (`not`) node in the AST.
   *
   * <p>This method performs type checking for the operand of a logical NOT expression. It supports
   * both scalar and collection types (one level of unwrapping):
   *
   * <ul>
   *   <li>If the operand is a singleton or a collection, the base element type is extracted.
   *   <li>Allowed base type is {@link Type#BOOLEAN}.
   *   <li>If the type is invalid, an error is added to the error list and {@link Type#ERROR} is
   *       returned.
   * </ul>
   *
   * <p>The type of the operand is stored in the {@code nodeTypes} map.
   *
   * @param ctx the context of the logical NOT node in the AST
   * @return the type of the operand if valid; otherwise {@link Type#ERROR}
   */
  @Override
  public Type visitLogicalNot(MultiModelOCLParser.LogicalNotContext ctx) {
    Type operandType = visit(ctx.operand);

    // Unwrap ¡T! and ¿T? (an empty operand gives an empty result), not collections
    Type baseType = TypeResolver.unwrapToScalar(operandType);

    if (baseType.isCollection()) {
      reportError(ctx, "Logical not requires Boolean type, got " + operandType);
      return Type.ERROR;
    }

    if (baseType != Type.BOOLEAN && baseType != Type.ERROR) {
      reportError(ctx, "Logical not requires Boolean type, got " + operandType);
      return Type.ERROR;
    }

    nodeTypes.put(ctx, operandType);
    return operandType;
  }

  // ==================== Cross-Metamodel Support ====================

  /**
   * Type checks fully qualified metaclass references.
   *
   * <p>Resolves qualified names like {@code spaceMission::Spacecraft} to their corresponding
   * metaclass types and handles navigation chains (typically {@code .allInstances()}).
   *
   * <p><b>Example:</b> {@code satelliteSystem::Satellite.allInstances()} → Set(Satellite)
   *
   * @param ctx The prefixed qualified name node
   * @return The result type after navigation
   */
  @Override
  public Type visitPrefixedQualified(MultiModelOCLParser.PrefixedQualifiedContext ctx) {
    String metamodel = ctx.metamodel.getText();
    String className = ctx.className.getText();

    // First try: EClass (metamodel::ClassName)
    EClass eClass = specification.resolveEClass(metamodel, className);
    if (eClass != null) {
      // In value position a type name is its EClass (#34): pkg::C.name, x.eClass() == pkg::C
      Type baseType =
          Type.metaclassType(
              TypeNames.isClassValue(ctx)
                  ? org.eclipse.emf.ecore.EcorePackage.Literals.ECLASS
                  : eClass);
      nodeTypes.put(ctx, baseType);
      return typeNavigationChain(ctx, baseType);
    }

    // Second try: Enum literal (EnumName::LiteralName), possibly navigated (Color::RED.op())
    org.eclipse.emf.ecore.EEnum eEnum = specification.resolveEEnum(metamodel);
    if (eEnum != null) {
      org.eclipse.emf.ecore.EEnumLiteral literal = eEnum.getEEnumLiteral(className);
      if (literal != null) {
        Type enumType = Type.enumType(eEnum);
        nodeTypes.put(ctx, enumType);
        return typeNavigationChain(ctx, enumType);
      }
    }

    if (!specification.getAvailableMetamodels().contains(metamodel)
        && !EcoreLookup.ECORE_METAMODEL.equals(metamodel)) {
      reportError(ctx.metamodel, "Unknown metamodel '" + metamodel + "'");
    } else {
      reportError(
          ctx.className, "Unknown class '" + className + "' in metamodel '" + metamodel + "'");
    }
    return Type.ERROR;
  }

  /**
   * Types the navigation chain of a qualified name, starting from {@code baseType}.
   *
   * @return the type after the last step, {@code baseType} for an empty chain
   */
  private Type typeNavigationChain(
      MultiModelOCLParser.PrefixedQualifiedContext ctx, Type baseType) {
    Type currentType = baseType;
    for (MultiModelOCLParser.NavigationChainCSContext nav : ctx.navigationChainCS()) {
      receiverStack.push(currentType);
      try {
        currentType = visit(nav);
      } finally {
        receiverStack.pop();
      }
      nodeTypes.put(nav, currentType);
    }
    return currentType;
  }

  // ==================== Navigation ====================

  /**
   * Delegates navigation chain type checking to navigation target.
   *
   * @param ctx The navigation chain node
   * @return The navigation result type
   */
  @Override
  public Type visitNavigationChainCS(MultiModelOCLParser.NavigationChainCSContext ctx) {
    if (ctx.AT_PRE() != null) {
      return lifecycle.atPre(ctx);
    }
    if (ctx.metaNavigationCS() != null) {
      return typeShorthand(ctx, ctx.metaNavigationCS());
    }
    return typeStep(ctx, ctx.navigationTargetCS());
  }

  /** Types one navigation step {@code .target} on the receiver on top of the stack. */
  private Type typeStep(
      ParserRuleContext step, MultiModelOCLParser.NavigationTargetCSContext target) {
    // values of statically unknown type (eGet results, #31) must be cast before use
    if (mirrors.rejectsUseOfUnknown(target)) {
      nodeTypes.put(step, Type.ERROR);
      return Type.ERROR;
    }
    return visit(target);
  }

  /**
   * Types the shorthand {@code x.#e1. … .en#} (#33) like its long form {@code x.introspect().e1. …
   * .en[.element()]}, without rewriting the tree, so that every error points to the original text.
   * The type of {@code x.introspect()} is recorded for the shorthand node, that of the whole step
   * for {@code nav}.
   */
  private Type typeShorthand(
      MultiModelOCLParser.NavigationChainCSContext nav,
      MultiModelOCLParser.MetaNavigationCSContext meta) {
    if (nav.getParent() instanceof MultiModelOCLParser.MetaNavigationCSContext) {
      reportError(
          meta.open,
          "Nested '#…#' is not allowed: a '#…#' already navigates on the meta-level — write the"
              + " steps without the inner '#', e.g. 'x.#eContainer().eContents()#'");
      nodeTypes.put(nav, Type.ERROR);
      return Type.ERROR;
    }
    if (mirrors.rejectsUseOfUnknown(meta)) {
      nodeTypes.put(nav, Type.ERROR);
      return Type.ERROR;
    }
    Type current = mirrors.openShorthand(meta, receiverStack.peek());
    nodeTypes.put(meta, current);
    if (current == Type.ERROR) {
      nodeTypes.put(nav, Type.ERROR);
      return Type.ERROR;
    }
    receiverStack.push(current);
    try {
      current = typeStep(meta.first, meta.first);
      nodeTypes.put(meta.first, current);
      for (MultiModelOCLParser.NavigationChainCSContext step : meta.steps) {
        receiverStack.pop();
        receiverStack.push(current);
        current = visit(step);
        nodeTypes.put(step, current);
      }
    } finally {
      receiverStack.pop();
    }
    Type result =
        current == Type.ERROR ? Type.ERROR : MirrorOperationTyping.closeShorthand(current);
    nodeTypes.put(nav, result);
    return result;
  }

  /**
   * Type checks property navigation.
   *
   * <p>Unwraps singleton {@code !T!} receivers before property access. After the RC2
   * iterator-variable fix all iterator vars are {@code ¡T!}, so this is the normal path for
   * navigating from iterator variables.
   *
   * @param ctx The property navigation node
   * @return The property type
   */
  @Override
  public Type visitPropertyNav(MultiModelOCLParser.PropertyNavContext ctx) {
    Type receiverType = receiverStack.peek();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    // Track whether the receiver was optional so we can propagate ?T? through navigation
    boolean receiverWasOptional = receiverType.isOptional();

    // Unwrap singleton !T! or optional ?T? to T for property access
    if (receiverType.isSingleton() || receiverType.isOptional()) {
      receiverType = receiverType.getElementType();
    }

    String propertyName = ctx.propertyAccess().propertyName.getText();
    Type resultType =
        typeCheckPropertyAccess(receiverType, propertyName, ctx.propertyAccess().propertyName);

    // Propagate optionality: ?T?.prop where prop : !R! → result is ?R?
    // Collections keep their type (absent optional → treated as empty collection)
    if (receiverWasOptional && resultType != Type.ERROR && resultType.isSingleton()) {
      resultType = Type.optional(resultType.getElementType());
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks operation navigation.
   *
   * <p>Delegates to the specific operation call visitor.
   *
   * @param ctx The operation navigation node
   * @return The operation result type
   */
  @Override
  public Type visitOperationNav(MultiModelOCLParser.OperationNavContext ctx) {
    return visit(ctx.operationCall());
  }

  /**
   * Delegates the navigation step {@code .oclIsNew()} to its predicate visitor.
   *
   * @param ctx The lifecycle-predicate navigation node
   * @return The predicate's result type
   */
  @Override
  public Type visitLifecycleNav(MultiModelOCLParser.LifecycleNavContext ctx) {
    return visit(ctx.lifecyclePredicateCS());
  }

  // ==================== Object-Lifecycle Predicates ====================

  /** Type checks {@code oclIsNew()}. See {@link LifecycleTyping#isNew}. */
  @Override
  public Type visitOclIsNewPred(MultiModelOCLParser.OclIsNewPredContext ctx) {
    return lifecycle.isNew(ctx);
  }

  /**
   * Type checks property access on a receiver.
   *
   * <p>Handles both singleton and collection receivers:
   *
   * <ul>
   *   <li><b>Singleton:</b> {@code person.name} → direct property access
   *   <li><b>Collection:</b> {@code companies.name} → implicit collect, returns a flattened
   *       collection whose Ctype combines the receiver's own unique/ordered flags with the
   *       navigated feature's flags (OCL#, Sect. 4.4.4, "e.p"): ordered = receiver-ordered ∨
   *       feature-ordered; unique = receiver-unique ∧ feature-unique. E.g. navigating {@code .name}
   *       (a singleton feature) over a {@code Sequence(Company)} receiver yields {@code
   *       Sequence(String)}, not a flat {@code Set(String)}.
   * </ul>
   *
   * @param receiverType The type of the receiver
   * @param propName The property name
   * @param ctx The parse tree context for error reporting
   * @return The property type (may be wrapped in collection)
   */
  private Type typeCheckPropertyAccess(
      Type receiverType, String propName, Token propertyNameToken) {
    Type receiverMember =
        receiverType.isCollection() ? receiverType.getElementType() : receiverType;
    String unionError = ClassOperationTyping.unionFeatureError(receiverMember, propName);
    if (unionError != null) {
      reportError(propertyNameToken, unionError);
      return Type.ERROR;
    }
    if (MirrorOperationTyping.isMirrorValued(receiverType)) {
      reportError(
          propertyNameToken,
          "Cannot access model property '"
              + propName
              + "' on "
              + receiverType
              + ": a mirror only offers meta-level operations — use element() to return to the"
              + " model level",
          "element()." + propName);
      return Type.ERROR;
    }

    // Implicit collect for collections
    if (receiverType.isCollection()) {
      Type elemType = receiverType.getElementType();

      if (!elemType.isMetaclassType()) {
        reportError(propertyNameToken, "Cannot navigate on non-object type");
        return Type.ERROR;
      }

      EStructuralFeature feature = findFeature(elemType.getEClass(), propName, propertyNameToken);
      return feature == null ? Type.ERROR : collectedFeatureType(receiverType, feature);
    }

    // Singleton property access
    if (receiverType.isMetaclassType()) {
      EStructuralFeature feature =
          findFeature(receiverType.getEClass(), propName, propertyNameToken);
      return feature == null ? Type.ERROR : FeatureTypeMapper.featureType(feature);
    }

    reportError(propertyNameToken, "Cannot access property on " + receiverType);
    return Type.ERROR;
  }

  /**
   * The feature {@code propName} of {@code eClass} or of one of its subtypes, or {@code null} after
   * reporting it as unknown.
   */
  private EStructuralFeature findFeature(EClass eClass, String propName, Token propertyNameToken) {
    EStructuralFeature feature = eClass.getEStructuralFeature(propName);
    if (feature == null) {
      feature = FeatureTypeMapper.findFeatureInSubtypes(eClass, propName);
    }
    if (feature == null) {
      reportError(propertyNameToken, unknownPropertyMessage(propName, eClass));
    }
    return feature;
  }

  /**
   * The type of navigating {@code feature} over the collection {@code receiverType} (implicit
   * collect). Combines the receiver's Ctype with the navigated feature's own Ctype (OCL#, Sect.
   * 4.4.4: "e.p" combines receiver and feature multiplicity via ω ∨ ω' for orderedness). A
   * single-valued feature contributes no ordering/duplication of its own (neutral element:
   * ordered=false, unique=true). Uniqueness is combined conservatively (AND): duplicates across
   * different receiver elements (or within a non-unique feature) can only be ruled out if neither
   * side allows them.
   */
  private static Type collectedFeatureType(Type receiverType, EStructuralFeature feature) {
    boolean featureOrdered = feature.isMany() && feature.isOrdered();
    boolean featureUnique = !feature.isMany() || feature.isUnique();
    boolean resultOrdered = receiverType.isOrdered() || featureOrdered;
    boolean resultUnique = receiverType.isUnique() && featureUnique;
    Type featureType = FeatureTypeMapper.featureType(feature);
    return Type.collectionKindFor(resultUnique, resultOrdered, featureType.getElementType());
  }

  static String unknownPropertyMessage(String propName, EClass eClass) {
    return "Unknown property '"
        + propName
        + "' on type '"
        + eClass.getName()
        + "'"
        + " (not found on declared type or any known subtype;"
        + " use oclIsKindOf + oclAsType to cast to the concrete subtype first)";
  }

  // ==================== Control Flow ====================

  /**
   * Type checks if-then-else expressions.
   *
   * <p>Validates:
   *
   * <ol>
   *   <li>Condition must be Boolean
   *   <li>Then and else branches must have compatible types
   * </ol>
   *
   * <p>Result type is the common supertype of both branches.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * if age >= 18 then 'adult' else 'minor' endif  // → String
   * if condition then 1 else 2.0 endif            // → Real (common supertype)
   * }</pre>
   *
   * @param ctx The if-expression node
   * @return The common supertype of both branches
   */
  @Override
  @SuppressWarnings("java:S3776")
  public Type visitIfExpCS(MultiModelOCLParser.IfExpCSContext ctx) {
    List<MultiModelOCLParser.ExpCSContext> allExps = ctx.expCS();

    int thenIndex = -1;
    int elseIndex = -1;
    for (int i = 0; i < ctx.getChildCount(); i++) {
      String text = ctx.getChild(i).getText();
      if ("then".equals(text) && thenIndex == -1) {
        thenIndex = ctx.getChild(i).getSourceInterval().a;
      }
      if ("else".equals(text) && elseIndex == -1) {
        elseIndex = ctx.getChild(i).getSourceInterval().a;
      }
    }

    List<MultiModelOCLParser.ExpCSContext> condExps = new ArrayList<>();
    List<MultiModelOCLParser.ExpCSContext> thenExps = new ArrayList<>();
    List<MultiModelOCLParser.ExpCSContext> elseExps = new ArrayList<>();

    for (MultiModelOCLParser.ExpCSContext exp : allExps) {
      int expIndex = exp.getStart().getTokenIndex();
      if (expIndex < thenIndex) {
        condExps.add(exp);
      } else if (expIndex < elseIndex) {
        thenExps.add(exp);
      } else {
        elseExps.add(exp);
      }
    }

    // Type-check condition
    Type condType = null;
    for (MultiModelOCLParser.ExpCSContext exp : condExps) {
      condType = visit(exp);
    }
    if (condType != null && condType != Type.ERROR) {
      // ¿Boolean? is allowed: an empty condition makes the result "no value" (OCL♯)
      Type condCheck = TypeResolver.unwrapToScalar(condType);
      if (condCheck.isCollection() || !condCheck.isConformantTo(Type.BOOLEAN)) {
        reportError(ctx, "If condition must be Boolean, got " + condType);
      }
    }

    // Type-check then-branch
    Type thenType = null;
    for (MultiModelOCLParser.ExpCSContext exp : thenExps) {
      thenType = visit(exp);
    }

    // Type-check else-branch
    Type elseType = null;
    for (MultiModelOCLParser.ExpCSContext exp : elseExps) {
      elseType = visit(exp);
    }

    if (thenType == null || elseType == null) {
      return Type.ERROR;
    }

    // Branches must have compatible types — mixing collection and scalar is an error
    boolean thenIsCollection = thenType.isCollection() && !thenType.isSingleton();
    boolean elseIsCollection = elseType.isCollection() && !elseType.isSingleton();
    if (thenIsCollection != elseIsCollection) {
      reportError(ctx, ERR_BRANCH_TYPES + thenType + AND_SEPARATOR + elseType);
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    // Both collections must have same kind (ordered/unique)
    if (thenIsCollection
        && elseIsCollection
        && (thenType.isOrdered() != elseType.isOrdered()
            || thenType.isUnique() != elseType.isUnique())) {
      reportError(ctx, ERR_BRANCH_TYPES + thenType + AND_SEPARATOR + elseType);
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    // Determine result type
    Type resultType;
    if (thenType.equals(elseType)) {
      resultType = thenType;
    } else if (thenType.isConformantTo(elseType)) {
      resultType = elseType;
    } else if (elseType.isConformantTo(thenType)) {
      resultType = thenType;
    } else {
      resultType = Type.commonSuperType(thenType, elseType);
      if (resultType == null || resultType == Type.ANY) {
        reportError(ctx, ERR_BRANCH_TYPES + thenType + AND_SEPARATOR + elseType);
        resultType = Type.ERROR;
      }
    }
    if (condType != null && condType.isOptional()) {
      resultType = liftOptional(resultType, condType, resultType);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Processes variable declarations (in let-expressions).
   *
   * @param ctx The variable declarations node
   * @return Type.ANY (not used)
   */
  @Override
  public Type visitVariableDeclarations(MultiModelOCLParser.VariableDeclarationsContext ctx) {
    for (MultiModelOCLParser.VariableDeclarationContext varDecl : ctx.variableDeclaration()) {
      visit(varDecl);
    }
    return Type.ANY; // Not used
  }

  /**
   * Whether {@code initializer} is an empty collection literal (e.g. {@code Sequence{}}) whose kind
   * conforms to the collection type {@code declared}. Such a literal holds no element, so it is a
   * valid initial value for every element type, although it is typed with element type {@code Any}.
   * The variable takes the declared type, so no {@code Any} element type escapes.
   *
   * @param initializer the initializer expression
   * @param initType the initializer's type
   * @param declared the declared type of the variable
   */
  static boolean isEmptyLiteralOf(ParserRuleContext initializer, Type initType, Type declared) {
    if (!declared.isCollection() || !initType.isCollection()) {
      return false;
    }
    ParseTree node = initializer;
    while (!(node instanceof MultiModelOCLParser.CollectionLiteralExpCSContext)
        && node.getChildCount() == 1) {
      node = node.getChild(0);
    }
    return node instanceof MultiModelOCLParser.CollectionLiteralExpCSContext literal
        && literal.arguments == null
        && literal.getText().equals(initializer.getText())
        && initType.getMultiplicity().isConformantTo(declared.getMultiplicity());
  }

  /**
   * Type checks a single variable declaration.
   *
   * <p>Validates:
   *
   * <ul>
   *   <li>No duplicate variable names in current scope
   *   <li>Initializer type conforms to declared type (if present), using singleton-unwrapping rules
   *       via {@link Type#conformsWithUnwrapping}
   * </ul>
   *
   * <p>The variable is registered with the declared type (not the wrapped initType) so that
   * downstream navigation operates on the correct member type.
   *
   * @param ctx The variable declaration node
   * @return The variable type
   */
  @Override
  public Type visitVariableDeclaration(MultiModelOCLParser.VariableDeclarationContext ctx) {
    String varName = ctx.varName.getText();

    // Variable already defined in Pass 1 - just look it up
    VariableSymbol symbol = symbolTable.resolveVariable(varName);
    if (symbol == null) {
      reportError(ctx, "Variable '" + varName + "' not found (Pass 1 error?)");
      return Type.ERROR;
    }

    // Type-check initializer
    Type initType = checkInitializer(ctx.varInit, symbol);

    // Check explicit type if present
    Type declaredType = symbol.getType();
    if (ctx.varType != null) {
      Type explicitType = visit(ctx.varType);

      // use standard isConformantTo first, then singleton-unwrapping
      if (!initType.isConformantTo(explicitType)
          && !Type.conformsWithUnwrapping(initType, explicitType)
          && !isEmptyLiteralOf(ctx.varInit, initType, explicitType)) {
        reportError(ctx, "Type mismatch: got " + initType + ", expected " + explicitType);
        return Type.ERROR;
      }

      // Always use the declared type for the variable so navigation on it uses
      // the correct (potentially more specific) type
      declaredType = explicitType;
      if (symbol.getType() == Type.ANY) {
        symbol.setType(declaredType);
      }
    } else {
      // No explicit type — refine symbol with inferred type from initializer
      if (declaredType == Type.ANY) {
        symbol.setType(initType);
        declaredType = initType;
      } else if (!initType.isConformantTo(declaredType)
          && !Type.conformsWithUnwrapping(initType, declaredType)) {
        reportError(ctx, "Type mismatch: got " + initType + ", expected " + declaredType);
      }
    }

    nodeTypes.put(ctx, declaredType);
    return declaredType;
  }

  // ==================== Literal Values ====================

  /**
   * Type checks integer literals.
   *
   * @param ctx The number literal node
   * @return Type.INTEGER
   */
  @Override
  public Type visitNumberLit(MultiModelOCLParser.NumberLitContext ctx) {
    String text = ctx.getText();
    Type type = text.contains(".") ? Type.DOUBLE : Type.INTEGER;
    nodeTypes.put(ctx, type);
    return type;
  }

  /**
   * Type checks string literals.
   *
   * @param ctx The string literal node
   * @return Type.STRING
   */
  @Override
  public Type visitStringLit(MultiModelOCLParser.StringLitContext ctx) {
    nodeTypes.put(ctx, Type.STRING);
    return Type.STRING;
  }

  /**
   * Type checks boolean literals.
   *
   * @param ctx The boolean literal node
   * @return Type.BOOLEAN
   */
  @Override
  public Type visitBooleanLit(MultiModelOCLParser.BooleanLitContext ctx) {
    nodeTypes.put(ctx, Type.BOOLEAN);
    return Type.BOOLEAN;
  }

  // ==================== Variable References ====================

  /**
   * Type checks {@code initializer} while {@code unbound} are marked as being initialized: there,
   * {@link #visitVariableExpCS} resolves their names to the variables they shadow, or reports an
   * error if there are none (the reference would fail at runtime as unbound).
   */
  private Type checkInitializer(ParserRuleContext initializer, VariableSymbol... unbound) {
    List<VariableSymbol> marked = new ArrayList<>();
    for (VariableSymbol variable : unbound) {
      if (variable != null && initializing.put(variable, Boolean.TRUE) == null) {
        marked.add(variable);
      }
    }
    try {
      return visit(initializer);
    } finally {
      marked.forEach(initializing::remove);
    }
  }

  /**
   * Type checks variable references.
   *
   * <p>Handles the special {@code null} keyword, which is the empty optional {@code ?Any?} = {@code
   * []} rather than a variable. All other names are resolved from the symbol table.
   *
   * @param ctx The variable expression node
   * @return The variable's type, or {@code ?Any?} for {@code null}
   */
  @Override
  public Type visitVariableExpCS(MultiModelOCLParser.VariableExpCSContext ctx) {
    String varName = ctx.varName.getText();

    // null is not valid in OCL# — use isEmpty() / notEmpty() instead
    if (varName.equals("null")) {
      reportError(
          ctx,
          "'null' is not a valid expression in OCL#. Use isEmpty() / notEmpty() to test optional"
              + " values.");
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    VariableSymbol symbol = symbolTable.resolveVariable(varName);
    if (symbol == null) {
      handleUndefinedSymbol(varName, ctx);
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }
    // inside its own initializer a name refers to the variable it shadows, as at runtime
    VariableSymbol own = symbol;
    while (symbol != null && initializing.containsKey(symbol)) {
      Scope outer = symbol.getDefiningScope().getEnclosingScope();
      symbol = outer == null ? null : outer.resolveVariable(varName);
    }
    if (symbol == null) {
      reportError(ctx, "Variable '" + own.getName() + "' is used in its own initializer");
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    if (symbol == currentResultSymbol && currentSection != ConstraintSectionKind.POST) {
      reportError(ctx, "'result' is only valid inside 'post' blocks");
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    Type varType = symbol.getType();
    nodeTypes.put(ctx, varType);
    return varType;
  }

  /**
   * Type checks {@code self} references.
   *
   * <p>Returns the type of the special {@code self} variable from the current context.
   *
   * @param ctx The self expression node
   * @return The context type (type of self)
   */
  @Override
  public Type visitSelfExpCS(MultiModelOCLParser.SelfExpCSContext ctx) {
    Symbol selfSymbol = symbolTable.resolveVariable("self");

    if (selfSymbol == null) {
      reportError(ctx, "'self' not defined in current context");
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    Type selfType = selfSymbol.getType();
    nodeTypes.put(ctx, selfType);
    return selfType;
  }

  // ==================== Collection Literals ====================

  /**
   * Type checks collection literal expressions.
   *
   * <p>Infers element type from collection arguments and constructs appropriate collection type.
   *
   * <p><b>Examples:</b>
   *
   * <ul>
   *   <li>{@code Set{1,2,3}} → Set(Integer)
   *   <li>{@code Bag{'a','b'}} → Bag(String)
   *   <li>{@code Sequence{}} → Sequence(Any)
   * </ul>
   *
   * @param ctx The collection literal node
   * @return The inferred collection type
   */
  @Override
  public Type visitCollectionLiteralExpCS(MultiModelOCLParser.CollectionLiteralExpCSContext ctx) {
    Type collectionType = visit(ctx.collectionKind);

    if (collectionType == Type.ERROR) {
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    // Empty collection: keep ANY as element type
    if (ctx.arguments == null) {
      nodeTypes.put(ctx, collectionType);
      return collectionType;
    }

    // Infer element type from arguments
    Type inferredElementType = visit(ctx.arguments);

    if (inferredElementType == Type.ERROR) {
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    // Create collection with inferred element type
    Type resultType = Type.preserveCollectionKind(collectionType, inferredElementType);

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks collection arguments (elements in collection literal).
   *
   * <p>Computes the common supertype of all elements.
   *
   * @param ctx The collection arguments node
   * @return The common element type
   */
  @Override
  public Type visitCollectionArguments(MultiModelOCLParser.CollectionArgumentsContext ctx) {
    Type commonType = null;

    for (MultiModelOCLParser.CollectionLiteralPartCSContext part : ctx.collectionLiteralPartCS()) {
      Type partType = visit(part);

      if (partType == Type.ERROR) {
        continue;
      }

      if (commonType == null) {
        commonType = partType;
      } else if (!partType.equals(commonType)) {
        Type superType = Type.commonSuperType(commonType, partType);
        commonType = (superType != null) ? superType : Type.ANY;
      }
    }

    return (commonType != null) ? commonType : Type.ANY;
  }

  /**
   * Type checks a collection literal part (element or range).
   *
   * <p>Handles:
   *
   * <ul>
   *   <li>Single elements: {@code 42}
   *   <li>Ranges: {@code 1..10} (both bounds must be Integer)
   * </ul>
   *
   * @param ctx The collection literal part node
   * @return The element type (Integer for ranges)
   */
  @Override
  public Type visitCollectionLiteralPartCS(MultiModelOCLParser.CollectionLiteralPartCSContext ctx) {
    Type firstType = visit(ctx.expCS(0));

    // Range: 1..10
    if (ctx.expCS().size() == 2) {
      Type secondType = visit(ctx.expCS(1));

      if (!firstType.isConformantTo(Type.INTEGER)) {
        reportError(ctx, "Range start must be Integer");
      }
      if (!secondType.isConformantTo(Type.INTEGER)) {
        reportError(ctx, "Range end must be Integer");
      }

      return Type.INTEGER;
    }

    return firstType;
  }

  // ==================== Collection Operations ====================

  /** Type checks {@code first()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitFirstOp(MultiModelOCLParser.FirstOpContext ctx) {
    return collections.first(ctx);
  }

  /** Type checks {@code last()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitLastOp(MultiModelOCLParser.LastOpContext ctx) {
    return collections.last(ctx);
  }

  /** Type checks {@code reverse()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitReverseOp(MultiModelOCLParser.ReverseOpContext ctx) {
    return collections.reverse(ctx);
  }

  /** Type checks {@code isEmpty()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitIsEmptyOp(MultiModelOCLParser.IsEmptyOpContext ctx) {
    return collections.isEmpty(ctx);
  }

  /** Type checks {@code notEmpty()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitNotEmptyOp(MultiModelOCLParser.NotEmptyOpContext ctx) {
    return collections.notEmpty(ctx);
  }

  /** Type checks {@code including()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitIncludingOp(MultiModelOCLParser.IncludingOpContext ctx) {
    return collections.including(ctx);
  }

  /** Type checks {@code excluding()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitExcludingOp(MultiModelOCLParser.ExcludingOpContext ctx) {
    return collections.excluding(ctx);
  }

  /** Type checks {@code includes()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitIncludesOp(MultiModelOCLParser.IncludesOpContext ctx) {
    return collections.includes(ctx);
  }

  /** Type checks {@code excludes()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitExcludesOp(MultiModelOCLParser.ExcludesOpContext ctx) {
    return collections.excludes(ctx);
  }

  /** Type checks {@code flatten()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitFlattenOp(MultiModelOCLParser.FlattenOpContext ctx) {
    return collections.flatten(ctx);
  }

  /** Type checks {@code union()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitUnionOp(MultiModelOCLParser.UnionOpContext ctx) {
    return collections.union(ctx);
  }

  /** Type checks {@code append()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAppendOp(MultiModelOCLParser.AppendOpContext ctx) {
    return collections.append(ctx);
  }

  // ==================== Aggregate Operations ====================

  /** Type checks {@code sum()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitSumOp(MultiModelOCLParser.SumOpContext ctx) {
    return collections.sum(ctx);
  }

  /** Type checks {@code max()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitMaxOp(MultiModelOCLParser.MaxOpContext ctx) {
    return collections.max(ctx);
  }

  /** Type checks {@code min()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitMinOp(MultiModelOCLParser.MinOpContext ctx) {
    return collections.min(ctx);
  }

  /** Type checks {@code avg()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAvgOp(MultiModelOCLParser.AvgOpContext ctx) {
    return collections.avg(ctx);
  }

  // ==================== Numeric Operations ====================

  /** Type checks {@code abs()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitAbsOp(MultiModelOCLParser.AbsOpContext ctx) {
    return numerics.abs(ctx);
  }

  /** Type checks {@code floor()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitFloorOp(MultiModelOCLParser.FloorOpContext ctx) {
    return numerics.floor(ctx);
  }

  /** Type checks {@code ceil()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitCeilOp(MultiModelOCLParser.CeilOpContext ctx) {
    return numerics.ceil(ctx);
  }

  /** Type checks {@code round()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitRoundOp(MultiModelOCLParser.RoundOpContext ctx) {
    return numerics.round(ctx);
  }

  /** Type checks {@code length()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitLengthOp(MultiModelOCLParser.LengthOpContext ctx) {
    return strings.length(ctx);
  }

  /** Type checks {@code size()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitSizeOp(MultiModelOCLParser.SizeOpContext ctx) {
    return collections.size(ctx);
  }

  /** Type checks {@code lift()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitLiftOp(MultiModelOCLParser.LiftOpContext ctx) {
    return collections.lift(ctx);
  }

  // ==================== Iterator Operations ====================

  /** Type checks {@code select()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitSelectOp(MultiModelOCLParser.SelectOpContext ctx) {
    return iterators.select(ctx);
  }

  /** Type checks {@code reject()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitRejectOp(MultiModelOCLParser.RejectOpContext ctx) {
    return iterators.reject(ctx);
  }

  /** Type checks {@code closure()}; see {@link IteratorOperationTyping#closure}. */
  @Override
  public Type visitClosureOp(MultiModelOCLParser.ClosureOpContext ctx) {
    return iterators.closure(ctx);
  }

  /** Type checks {@code collect()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitCollectOp(MultiModelOCLParser.CollectOpContext ctx) {
    return iterators.collect(ctx);
  }

  /** Type checks {@code forAll()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitForAllOp(MultiModelOCLParser.ForAllOpContext ctx) {
    return iterators.forAll(ctx);
  }

  /** Type checks {@code exists()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitExistsOp(MultiModelOCLParser.ExistsOpContext ctx) {
    return iterators.exists(ctx);
  }

  @Override
  public Type visitIteratorMissingBody(MultiModelOCLParser.IteratorMissingBodyContext ctx) {
    String opName = ctx.op.getText();
    org.antlr.v4.runtime.Token start = ctx.getStart();
    org.antlr.v4.runtime.Token stop = ctx.getStop(); // closing ')'
    int endLine = stop != null ? stop.getLine() : start.getLine();
    int endCol =
        stop != null
            ? stop.getCharPositionInLine() + stop.getText().length()
            : start.getCharPositionInLine() + ctx.getText().length();
    reportSpanError(
        start,
        endLine,
        endCol,
        "'" + opName + "' requires '| <body>' after the iterator variable(s)");
    return Type.ERROR;
  }

  @Override
  public Type visitNoArgOpWithArgs(MultiModelOCLParser.NoArgOpWithArgsContext ctx) {
    // Visit args so their own errors surface, then report the operation error.
    for (MultiModelOCLParser.ExpCSContext arg : ctx.args) {
      visit(arg);
    }
    String opName = ctx.op.getText();
    org.antlr.v4.runtime.Token start = ctx.getStart();
    org.antlr.v4.runtime.Token stop = ctx.getStop();
    int endLine = stop != null ? stop.getLine() : start.getLine();
    int endCol =
        stop != null
            ? stop.getCharPositionInLine() + stop.getText().length()
            : start.getCharPositionInLine() + ctx.getText().length();
    reportSpanError(start, endLine, endCol, "'" + opName + "' takes no arguments");
    return Type.ERROR;
  }

  /** Whether {@code name} is a catalog operation called with empty parens, e.g. {@code sum()}. */
  private static boolean takesNoArguments(String name) {
    return OclOperations.lookup(name)
        .map(op -> op.params().isEmpty() && op.family() != OclOperation.Family.ITERATOR)
        .orElse(false);
  }

  @Override
  public Type visitOpMissingParens(MultiModelOCLParser.OpMissingParensContext ctx) {
    org.antlr.v4.runtime.Token op = ctx.op;
    String name = op.getText();
    String suggestion;
    String message;
    if (takesNoArguments(name)) {
      suggestion = name + "()";
      message = "'" + name + "' is an operation — add parentheses: '" + suggestion + "'";
    } else {
      suggestion = name + "(...)";
      message = "'" + name + "' is an operation that requires arguments — use '" + suggestion + "'";
    }
    reportError(op, message, suggestion);
    return Type.ERROR;
  }

  // ==================== String Operations ====================

  /** Type checks {@code concat()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitConcatOp(MultiModelOCLParser.ConcatOpContext ctx) {
    return strings.concat(ctx);
  }

  /** Type checks {@code substring()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitSubstringOp(MultiModelOCLParser.SubstringOpContext ctx) {
    return strings.substring(ctx);
  }

  /** Type checks {@code toUpper()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitToUpperOp(MultiModelOCLParser.ToUpperOpContext ctx) {
    return strings.toUpper(ctx);
  }

  /** Type checks {@code toLower()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitToLowerOp(MultiModelOCLParser.ToLowerOpContext ctx) {
    return strings.toLower(ctx);
  }

  /** Type checks {@code indexOf()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitIndexOfOp(MultiModelOCLParser.IndexOfOpContext ctx) {
    return strings.indexOf(ctx);
  }

  /** Type checks {@code equalsIgnoreCase()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitEqualsIgnoreCaseOp(MultiModelOCLParser.EqualsIgnoreCaseOpContext ctx) {
    return strings.equalsIgnoreCase(ctx);
  }

  // ==================== Type Operations ====================

  /** Type checks {@code oclIsKindOf(T)}. See {@link MetamodelOperationTyping#isKindOf}. */
  @Override
  public Type visitOclIsKindOfOp(MultiModelOCLParser.OclIsKindOfOpContext ctx) {
    return metamodelOperations.isKindOf(ctx);
  }

  /** Type checks {@code oclIsTypeOf(T)}. See {@link MetamodelOperationTyping#isTypeOf}. */
  @Override
  public Type visitOclIsTypeOfOp(MultiModelOCLParser.OclIsTypeOfOpContext ctx) {
    return metamodelOperations.isTypeOf(ctx);
  }

  /** Type checks {@code oclAsType(T)}. See {@link MetamodelOperationTyping#asType}. */
  @Override
  public Type visitOclAsTypeOp(MultiModelOCLParser.OclAsTypeOpContext ctx) {
    return metamodelOperations.asType(ctx);
  }

  // ==================== Metamodel Operations ====================
  /** Type checks {@code allDirectInstances()}, see {@link MetamodelOperationTyping}. */
  @Override
  public Type visitAllDirectInstancesOp(MultiModelOCLParser.AllDirectInstancesOpContext ctx) {
    return metamodelOperations.allInstances(ctx, "allDirectInstances");
  }

  /**
   * Type checks {@code allIndirectInstances()}, see {@link MetamodelOperationTyping#allInstances}.
   */
  @Override
  public Type visitAllIndirectInstancesOp(MultiModelOCLParser.AllIndirectInstancesOpContext ctx) {
    return metamodelOperations.allInstances(ctx, "allIndirectInstances");
  }

  /** Type checks {@code oclIsIndirectKindOf(T)}, see {@link MetamodelOperationTyping}. */
  @Override
  public Type visitOclIsIndirectKindOfOp(MultiModelOCLParser.OclIsIndirectKindOfOpContext ctx) {
    return metamodelOperations.isIndirectKindOf(ctx);
  }

  /** Type checks {@code allInstances()}. See {@link MetamodelOperationTyping#allInstances}. */
  @Override
  public Type visitAllInstancesOp(MultiModelOCLParser.AllInstancesOpContext ctx) {
    return metamodelOperations.allInstances(ctx);
  }

  // ==================== Not Yet Implemented ====================

  /** Placeholder for message operator (^). */
  @Override
  public Type visitMessage(MultiModelOCLParser.MessageContext ctx) {
    Type leftType = visit(ctx.left);

    reportWarning(ctx, "Message operator '^' not yet implemented");

    nodeTypes.put(ctx, leftType);
    return leftType;
  }

  // ==================== Delegation & Miscellaneous ====================
  @Override
  public Type visitPrefixedExpr(MultiModelOCLParser.PrefixedExprContext ctx) {
    return visit(ctx.prefixedExpCS());
  }

  /**
   * Visits a literal node in the AST.
   *
   * <p>Delegates type checking to the underlying literal expression.
   *
   * @param ctx the context of the literal node in the AST
   * @return the type of the literal expression
   */
  @Override
  public Type visitLiteral(MultiModelOCLParser.LiteralContext ctx) {
    return visit(ctx.literalExpCS());
  }

  /**
   * Visits a conditional (if-then-else) node in the AST.
   *
   * <p>Delegates type checking to the underlying if-expression.
   *
   * @param ctx the context of the conditional node in the AST
   * @return the type of the if-expression
   */
  @Override
  public Type visitConditional(MultiModelOCLParser.ConditionalContext ctx) {
    return visit(ctx.ifExpCS());
  }

  /**
   * Visits a let-binding node in the AST.
   *
   * <p>Delegates type checking to the underlying let-expression.
   *
   * @param ctx the context of the let-binding node in the AST
   * @return the type of the let-expression
   */
  @Override
  public Type visitLetBinding(MultiModelOCLParser.LetBindingContext ctx) {
    return visit(ctx.letExpCS());
  }

  /**
   * Type-checks a {@code let} expression.
   *
   * <p>Retrieves the {@link Scope} pre-annotated by Pass 1, enters it, then type-checks all
   * variable declarations in order before type-checking each body expression in sequence. The type
   * of the last body expression is registered as the result type of the {@code let} expression.
   *
   * @param ctx the parse tree node for the {@code let} expression, containing the variable
   *     declaration list and one or more body expressions
   * @return the type of the last body expression; or {@link Type#ERROR} if no scope annotation is
   *     found, or the body contains no expressions
   */
  @Override
  public Type visitLetExpCS(MultiModelOCLParser.LetExpCSContext ctx) {
    Scope letScope = scopeAnnotator.getScope(ctx);
    if (letScope == null) {
      reportError(ctx, ERR_NO_SCOPE);

      return Type.ERROR;
    }

    symbolTable.enterScope(letScope);

    try {
      visit(ctx.variableDeclarations());

      List<MultiModelOCLParser.ExpCSContext> allExps = ctx.expCS();
      Type bodyType = null;
      for (MultiModelOCLParser.ExpCSContext exp : allExps) {
        bodyType = visit(exp);
      }

      if (bodyType == null) {
        reportError(ctx, "Let body empty");
        bodyType = Type.ERROR;
      }

      nodeTypes.put(ctx, bodyType);
      return bodyType;
    } finally {
      symbolTable.exitScope();
    }
  }

  /**
   * Visits a collection literal node in the AST.
   *
   * <p>Delegates type checking to the underlying collection literal expression.
   *
   * @param ctx the context of the collection literal node in the AST
   * @return the type of the collection literal expression
   */
  @Override
  public Type visitCollectionLiteral(MultiModelOCLParser.CollectionLiteralContext ctx) {
    return visit(ctx.collectionLiteralExpCS());
  }

  /**
   * Visits a type literal node in the AST.
   *
   * <p>Delegates type checking to the underlying type literal expression.
   *
   * @param ctx the context of the type literal node in the AST
   * @return the type of the type literal expression
   */
  @Override
  public Type visitTypeLiteral(MultiModelOCLParser.TypeLiteralContext ctx) {
    return visit(ctx.typeLiteralExpCS());
  }

  /**
   * Visits a nested expression node in the AST.
   *
   * <p>Delegates type checking to the underlying nested expression.
   *
   * @param ctx the context of the nested expression node in the AST
   * @return the type of the nested expression
   */
  @Override
  public Type visitNested(MultiModelOCLParser.NestedContext ctx) {
    return visit(ctx.nestedExpCS());
  }

  /**
   * Visits a 'self' expression node in the AST.
   *
   * <p>Delegates type checking to the underlying self expression.
   *
   * @param ctx the context of the self expression node in the AST
   * @return the type of the self expression
   */
  @Override
  public Type visitSelf(MultiModelOCLParser.SelfContext ctx) {
    return visit(ctx.selfExpCS());
  }

  /**
   * Visits a variable reference node in the AST.
   *
   * <p>Delegates type checking to the underlying variable expression.
   *
   * @param ctx the context of the variable reference node in the AST
   * @return the type of the variable expression
   */
  @Override
  public Type visitVariable(MultiModelOCLParser.VariableContext ctx) {
    return visit(ctx.variableExpCS());
  }

  /**
   * Visits a nested expression node in the AST.
   *
   * <p>A nested expression may contain one or more sub-expressions. This method performs the
   * following steps:
   *
   * <ul>
   *   <li>Checks whether the nested expression contains any sub-expressions; if empty, an error is
   *       reported and {@link Type#ERROR} is returned.
   *   <li>Iterates over all sub-expressions, visiting each one and updating the resulting type to
   *       the type of the last sub-expression.
   *   <li>Stores the resulting type in {@code nodeTypes}.
   * </ul>
   *
   * @param ctx the context of the nested expression node in the AST
   * @return the type of the last sub-expression if any exist; otherwise {@link Type#ERROR}
   */
  @Override
  public Type visitNestedExpCS(MultiModelOCLParser.NestedExpCSContext ctx) {
    List<MultiModelOCLParser.ExpCSContext> exps = ctx.expCS();
    if (exps.isEmpty()) {
      reportError(ctx, "Empty nested expression");
      nodeTypes.put(ctx, Type.ERROR);
      return Type.ERROR;
    }

    Type resultType = null;
    for (MultiModelOCLParser.ExpCSContext exp : exps) {
      resultType = visit(exp);
    }

    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  // ==================== New Iterator Operations ====================

  /** Type checks {@code one()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitOneOp(MultiModelOCLParser.OneOpContext ctx) {
    return iterators.one(ctx);
  }

  /** Type checks {@code any()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitAnyOp(MultiModelOCLParser.AnyOpContext ctx) {
    return iterators.any(ctx);
  }

  /** Type checks {@code isUnique()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitIsUniqueOp(MultiModelOCLParser.IsUniqueOpContext ctx) {
    return iterators.isUnique(ctx);
  }

  /** Type checks {@code sortedBy()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitSortedByOp(MultiModelOCLParser.SortedByOpContext ctx) {
    return iterators.sortedBy(ctx);
  }

  /** Type checks {@code collectNested()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitCollectNestedOp(MultiModelOCLParser.CollectNestedOpContext ctx) {
    return iterators.collectNested(ctx);
  }

  /** Type checks {@code iterate()}; see {@link IteratorOperationTyping}. */
  @Override
  public Type visitIterateOp(MultiModelOCLParser.IterateOpContext ctx) {
    return iterators.iterate(ctx);
  }

  // ==================== New Collection Conversion Operations ====================

  /** Type checks {@code asSet()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAsSetOp(MultiModelOCLParser.AsSetOpContext ctx) {
    return collections.asSet(ctx);
  }

  /** Type checks {@code asBag()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAsBagOp(MultiModelOCLParser.AsBagOpContext ctx) {
    return collections.asBag(ctx);
  }

  /** Type checks {@code asSequence()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAsSequenceOp(MultiModelOCLParser.AsSequenceOpContext ctx) {
    return collections.asSequence(ctx);
  }

  /** Type checks {@code asOrderedSet()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAsOrderedSetOp(MultiModelOCLParser.AsOrderedSetOpContext ctx) {
    return collections.asOrderedSet(ctx);
  }

  // ==================== New Collection Operations ====================

  /** Type checks {@code includesAll()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitIncludesAllOp(MultiModelOCLParser.IncludesAllOpContext ctx) {
    return collections.includesAll(ctx);
  }

  /** Type checks {@code excludesAll()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitExcludesAllOp(MultiModelOCLParser.ExcludesAllOpContext ctx) {
    return collections.excludesAll(ctx);
  }

  /** Type checks {@code count()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitCountOp(MultiModelOCLParser.CountOpContext ctx) {
    return collections.count(ctx);
  }

  /** Type checks {@code intersection()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitIntersectionOp(MultiModelOCLParser.IntersectionOpContext ctx) {
    return collections.intersection(ctx);
  }

  /** Type checks {@code symmetricDifference()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitSymmetricDifferenceOp(MultiModelOCLParser.SymmetricDifferenceOpContext ctx) {
    return collections.symmetricDifference(ctx);
  }

  /** Type checks {@code prepend()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitPrependOp(MultiModelOCLParser.PrependOpContext ctx) {
    return collections.prepend(ctx);
  }

  /** Type checks {@code insertAt()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitInsertAtOp(MultiModelOCLParser.InsertAtOpContext ctx) {
    return collections.insertAt(ctx);
  }

  /** Type checks {@code subSequence()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitSubSequenceOp(MultiModelOCLParser.SubSequenceOpContext ctx) {
    return collections.subSequence(ctx);
  }

  /** Type checks {@code at()}; see {@link CollectionOperationTyping}. */
  @Override
  public Type visitAtOp(MultiModelOCLParser.AtOpContext ctx) {
    return collections.at(ctx);
  }

  /** Type checks {@code ceiling()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitCeilingOp(MultiModelOCLParser.CeilingOpContext ctx) {
    return numerics.ceiling(ctx);
  }

  /** Type checks {@code div()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitDivOp(MultiModelOCLParser.DivOpContext ctx) {
    return numerics.div(ctx);
  }

  /** Type checks {@code mod()}; see {@link NumericOperationTyping}. */
  @Override
  public Type visitModOp(MultiModelOCLParser.ModOpContext ctx) {
    return numerics.mod(ctx);
  }

  // ==================== New String Operations ====================

  /** Type checks {@code toInteger()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitToIntegerOp(MultiModelOCLParser.ToIntegerOpContext ctx) {
    return strings.toInteger(ctx);
  }

  /** Type checks {@code toReal()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitToRealOp(MultiModelOCLParser.ToRealOpContext ctx) {
    return strings.toReal(ctx);
  }

  /** Type checks {@code characters()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitCharactersOp(MultiModelOCLParser.CharactersOpContext ctx) {
    return strings.characters(ctx);
  }

  /** Type checks {@code matches()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitMatchesOp(MultiModelOCLParser.MatchesOpContext ctx) {
    return strings.matches(ctx);
  }

  /** Type checks {@code substituteAll()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitSubstituteAllOp(MultiModelOCLParser.SubstituteAllOpContext ctx) {
    return strings.substituteAll(ctx);
  }

  /** Type checks {@code substituteFirst()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitSubstituteFirstOp(MultiModelOCLParser.SubstituteFirstOpContext ctx) {
    return strings.substituteFirst(ctx);
  }

  /** Type checks {@code tokenize()}; see {@link StringOperationTyping}. */
  @Override
  public Type visitTokenizeOp(MultiModelOCLParser.TokenizeOpContext ctx) {
    return strings.tokenize(ctx);
  }

  /**
   * Visits a type literal expression node in the AST.
   *
   * <p>This method delegates type checking to the underlying type literal node. The type literal
   * represents a type as an expression (e.g., a class or primitive type).
   *
   * @param ctx the context of the type literal expression node in the AST
   * @return the type of the underlying type literal
   */
  @Override
  public Type visitTypeLiteralExpCS(MultiModelOCLParser.TypeLiteralExpCSContext ctx) {
    return visit(ctx.typeLiteralCS());
  }

  /**
   * Visits a property access node in the AST.
   *
   * <p>This method performs type checking for property access expressions, e.g., accessing a field
   * or attribute of an object or element of a collection.
   *
   * @param ctx the context of the property access node in the AST
   * @return the type of the accessed property
   */
  @Override
  public Type visitPropertyAccess(MultiModelOCLParser.PropertyAccessContext ctx) {
    Type receiverType = receiverStack.peek();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    String propertyName = ctx.propertyName.getText();
    Type resultType = typeCheckPropertyAccess(receiverType, propertyName, ctx.propertyName);
    nodeTypes.put(ctx, resultType);
    return resultType;
  }

  /**
   * Visits a collection operation node in the AST.
   *
   * <p>Delegates type checking to the underlying collection operation expression.
   *
   * @param ctx the context of the collection operation node in the AST
   * @return the type of the collection operation expression
   */
  @Override
  public Type visitCollectionOperation(MultiModelOCLParser.CollectionOperationContext ctx) {
    return visit(ctx.collectionOpCS());
  }

  /**
   * Visits a string operation node in the AST.
   *
   * <p>Delegates type checking to the underlying string operation expression.
   *
   * @param ctx the context of the string operation node in the AST
   * @return the type of the string operation expression
   */
  @Override
  public Type visitStringOperation(MultiModelOCLParser.StringOperationContext ctx) {
    return visit(ctx.stringOpCS());
  }

  /**
   * Visits an iterator operation node in the AST.
   *
   * <p>Delegates type checking to the underlying iterator operation expression.
   *
   * @param ctx the context of the iterator operation node in the AST
   * @return the type of the iterator operation expression
   */
  @Override
  public Type visitIteratorOperation(MultiModelOCLParser.IteratorOperationContext ctx) {
    return visit(ctx.iteratorOpCS());
  }

  /**
   * Visits a type operation node in the AST.
   *
   * <p>Delegates type checking to the underlying type operation expression.
   *
   * @param ctx the context of the type operation node in the AST
   * @return the type of the type operation expression
   */
  @Override
  public Type visitTypeOperation(MultiModelOCLParser.TypeOperationContext ctx) {
    return visit(ctx.typeOpCS());
  }

  // ==================== Unknown Operator Catch-All ====================

  /** Keyword binary operators — candidates for "did you mean?" suggestions. */
  private static final java.util.List<String> KNOWN_BINARY_OPS =
      java.util.List.of("and", "or", "xor", "implies");

  @Override
  public Type visitUnknownBinaryOp(MultiModelOCLParser.UnknownBinaryOpContext ctx) {
    visit(ctx.left);
    visit(ctx.right);

    String typed = ctx.op.getText();

    // Find the closest keyword operator; "did you mean" only when it is close enough
    String best = SuggestionProvider.closest(typed, KNOWN_BINARY_OPS);
    String message;
    String suggestion;
    if (SuggestionProvider.isClose(typed, best)) {
      message = "Unknown operator '" + typed + ERR_DID_YOU_MEAN + best + "'?";
      suggestion = best;
    } else {
      message = "Unknown operator '" + typed + "' — this operator does not exist";
      suggestion = best; // still offer a Quick Fix to the closest keyword op
    }

    reportError(ctx.op, message, suggestion);

    nodeTypes.put(ctx, Type.ERROR);
    return Type.ERROR;
  }

  @Override
  public Type visitUnknownOperation(MultiModelOCLParser.UnknownOperationContext ctx) {
    return visit(ctx.unknownOpCS());
  }

  @Override
  public Type visitUnknownOpCS(MultiModelOCLParser.UnknownOpCSContext ctx) {
    // introspect(), element() and the mirror whitelist are not grammar keywords (#31)
    java.util.Optional<Type> mirrorResult = mirrors.check(ctx);
    if (mirrorResult.isPresent()) {
      return mirrorResult.get();
    }
    // oclInstances(), oclSubtypes(), oclAllSubtypes() are no grammar keywords either (#34)
    java.util.Optional<Type> classResult = classOperations.check(ctx);
    if (classResult.isPresent()) {
      return classResult.get();
    }
    for (MultiModelOCLParser.ExpCSContext arg : ctx.args) {
      visit(arg);
    }
    String typed = ctx.opName.getText();
    String close = SuggestionProvider.closeOperation(typed); // within threshold
    String best = SuggestionProvider.closestOperation(typed); // unconditional best

    String message;
    String suggestion; // stored for Quick Fix — always the best candidate
    if (close != null) {
      // Close enough: "did you mean?"
      message = ERR_UNKNOWN_OP + typed + ERR_DID_YOU_MEAN + close + "'?";
      suggestion = close;
    } else if (best != null) {
      // Too far for a confident suggestion, but we still offer a fix in the tooltip
      message = ERR_UNKNOWN_OP + typed + ERR_OP_DOES_NOT_EXIST;
      suggestion = best;
    } else {
      message = ERR_UNKNOWN_OP + typed + ERR_OP_DOES_NOT_EXIST;
      suggestion = null;
    }

    reportError(ctx.opName, message, suggestion);

    nodeTypes.put(ctx, Type.ERROR);
    return Type.ERROR;
  }

  /**
   * Visits a 'onespace' lexical token in the AST.
   *
   * <p>This node represents a whitespace token and has type {@link Type#ANY}.
   *
   * @param ctx the context of the onespace token in the AST
   * @return {@link Type#ANY} since it represents a lexical token
   */
  @Override
  public Type visitOnespace(MultiModelOCLParser.OnespaceContext ctx) {
    return Type.ANY; // Lexical token
  }

  // ==================== Accessors ====================
  /**
   * Returns the computed type annotations for the parse tree.
   *
   * <p>This property is used by the evaluation phase to access pre-computed type information for
   *
   * <p>type-dependent operations.
   *
   * @return The parse tree property mapping nodes to types
   */
  public ParseTreeProperty<Type> getNodeTypes() {
    return nodeTypes;
  }

  /**
   * Enables the syntax-recovery diagnostics over the token stream (missing operator or operand,
   * doubled commas); without it, they are not reported.
   *
   * @param tokens The ANTLR token stream
   */
  public void setTokenStream(org.antlr.v4.runtime.TokenStream tokens) {
    // Eagerly fill the token buffer so all tokens are accessible by index,
    // even tokens that ANTLR's error recovery consumed (or skipped) during parsing.
    if (tokens instanceof org.antlr.v4.runtime.BufferedTokenStream bts) {
      bts.fill();
    }
    this.syntaxRecovery = new SyntaxRecoveryReporter(tokens, this::reportSpanError);
  }

  /** Exposes this visitor's state to the operation-family type checkers. */
  private final class TypingContext implements OperationTypingContext {
    @Override
    public Type receiver() {
      return receiverStack.peek();
    }

    @Override
    public Type check(ParserRuleContext expression) {
      return visit(expression);
    }

    @Override
    public Type checkInitializer(ParserRuleContext initializer, VariableSymbol... unbound) {
      return TypeCheckVisitor.this.checkInitializer(initializer, unbound);
    }

    @Override
    public void error(ParserRuleContext ctx, String message) {
      reportError(ctx, message);
    }

    @Override
    public void error(Token token, String message) {
      reportError(token, message);
    }

    @Override
    public void error(Token token, String message, String suggestion) {
      reportError(token, message, suggestion);
    }

    @Override
    public void spanError(Token start, int endLine, int endColumn, String message) {
      reportSpanError(start, endLine, endColumn, message);
    }

    @Override
    public int errorCount() {
      return errors.getErrors().size();
    }

    @Override
    public boolean hasParseErrors(ParserRuleContext ctx) {
      return syntaxRecovery.hasParseErrors(ctx);
    }

    @Override
    public ConstraintSectionKind section() {
      return currentSection;
    }

    @Override
    public void warning(ParserRuleContext ctx, String message) {
      reportWarning(ctx, message);
    }

    @Override
    public void recordType(ParserRuleContext ctx, Type type) {
      nodeTypes.put(ctx, type);
    }

    @Override
    public SymbolTable symbolTable() {
      return symbolTable;
    }

    @Override
    public ScopeAnnotator scopes() {
      return scopeAnnotator;
    }

    @Override
    public ModelAccess metamodels() {
      return specification;
    }
  }
}
