/*******************************************************************************
 * Copyright (c) 2012, 2016 University of Mannheim: Chair for Software Engineering
 * Copyright (c) 2026 Max Oesterle
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Ralph Gerbig - initial API and implementation and initial documentation
 *    Arne Lange - ocl2 implementation
 *    Max Oesterle - OCL implementation, extensive refactoring and extensions
 *******************************************************************************/
grammar MultiModelOCL;

// ============================================================================
// CONTEXT & CONSTRAINTS
// ============================================================================

contextDeclCS
:
    classifierContextCS+
;

classifierContextCS
:
    CONTEXT
    (ID ':')?
    (metamodel=ID '::' className=ID | contextName=ID | contextTypeListCS)
    ('::' operationName=ID '(' operationParamListCS? ')' (':' returnType=typeExpCS)?)?
    invCS* preCS* postCS*
;

// 'context {A, B} inv: …' (#34): one invariant for unrelated classes; 'self' offers the features
// that every listed class has with the same type.
contextTypeListCS
:
    '{' types+=contextTypeCS (',' types+=contextTypeCS)+ '}'
;

contextTypeCS
:
    metamodel=ID '::' className=ID
    | contextName=ID
;

// Operation parameters (context Type::operation(name: Type, ...)), as in standard OCL. The evaluator
// does not invoke operations: a pre-state and a post-state model snapshot stand for the states before
// and after the call, and parameters (like 'result') are bound to an empty value.
operationParamListCS
:
    operationParamCS (',' operationParamCS)*
;

operationParamCS
:
    paramName=ID ':' paramType=typeExpCS
;

invCS
:
    'inv' (ID ('(' specificationCS ')')?)? ':' annotationCS* specificationCS
;

// Precondition / postcondition blocks with standard OCL semantics: 'pre' is evaluated on the
// pre-state model, 'post' on the post-state model, where '@pre' reads the pre-state value.
preCS
:
    'pre' (ID ('(' specificationCS ')')?)? ':' annotationCS* specificationCS
;

postCS
:
    'post' (ID ('(' specificationCS ')')?)? ':' annotationCS* specificationCS
;

// Constraint annotations (@severity / @message) placed between ':' and the body expression.
annotationCS
:
    AT_SEVERITY severityValue=ID   # severityAnnotation
    | AT_MESSAGE message=STRING    # messageAnnotation
;

CONTEXT: 'context';
AT_SEVERITY: '@severity';
AT_MESSAGE: '@message';
AT_PRE: '@pre';

// ============================================================================
// TYPE SYSTEM
// ============================================================================

typeExpCS
:
    typeNameExpCS
    | typeLiteralCS
;

typeLiteralCS
:
    primitiveTypeCS
    | collectionTypeCS
;

collectionTypeCS
:
    collectionKind=collectionTypeIdentifier ('(' typeExpCS ')' | '<' typeExpCS '>')?
;

collectionTypeIdentifier
:
    'Collection' | 'Bag' | 'OrderedSet' | 'Sequence' | 'Set'
;

primitiveTypeCS
:
    'Boolean' | 'Integer' | 'Real' | 'String' | 'ID' | 'UnlimitedNatural' | 'OclAny'
;

COLONCOLON : '::' ;

typeNameExpCS
:
    metamodel=ID COLONCOLON className=ID
    | unqualified=ID
;

// ============================================================================
// EXPRESSIONS
// ============================================================================

specificationCS
:
    expCS*
;

expCS
:
    infixedExpCS
;

// Infix operations with precedence
infixedExpCS
:
    prefixedExpCS                                                           # prefixedExpr
    | left=infixedExpCS op=('*'|'/') right=infixedExpCS                    # multiplicative
    | left=infixedExpCS op=('+'|'-') right=infixedExpCS                    # additive
    | left=infixedExpCS op='==' right=infixedExpCS                         # equalityComparison
    | left=infixedExpCS op='!=' right=infixedExpCS                         # inequalityComparison
    | left=infixedExpCS op=INVALID_OP_SEQ right=infixedExpCS              # invalidBinaryOp
    | left=infixedExpCS op=MULTI_EQ right=infixedExpCS                    # multiEqualsOp
    | left=infixedExpCS '=' right=infixedExpCS                             # singleEqualsOp
    | left=infixedExpCS op='<' right=infixedExpCS                          # lessThanComparison
    | left=infixedExpCS op='<=' right=infixedExpCS                         # lessThanOrEqualComparison
    | left=infixedExpCS op='>' right=infixedExpCS                          # greaterThanComparison
    | left=infixedExpCS op='>=' right=infixedExpCS                         # greaterThanOrEqualComparison
    | left=infixedExpCS op='^' right=infixedExpCS                          # message
    | left=infixedExpCS op='and' right=infixedExpCS                        # logicalAnd
    | left=infixedExpCS op='or' right=infixedExpCS                         # logicalOr
    | left=infixedExpCS op='xor' right=infixedExpCS                        # logicalXor
    | left=infixedExpCS op='implies' right=infixedExpCS                    # implication
    | left=infixedExpCS op=ID right=infixedExpCS                           # unknownBinaryOp
;

// Prefix operations and navigation
prefixedExpCS
:
    base=primaryExpCS navigation=navigationChainCS*                         # primaryWithNav
    | '-' operand=prefixedExpCS                                             # unaryMinus
    | 'not' operand=prefixedExpCS                                           # logicalNot
    | metamodel=ID '::' className=ID navigation=navigationChainCS*         # prefixedQualified
;

navigationChainCS
:
    '.' navigationTargetCS
    | '.' metaNavigationCS
    | AT_PRE
;

// Shorthand for linguistic navigation (#33): 'x.#e1. … .en#' means 'x.introspect().e1. … .en',
// followed by 'element()' if the chain ends on mirrors. The steps inside are ordinary navigation
// steps; a nested '#…#' among them parses (as a navigationChainCS) and is rejected by the type
// checker with a precise message.
metaNavigationCS
:
    open=HASH first=navigationTargetCS steps+=navigationChainCS* close=HASH
;

HASH: '#';

// operationCall must come before propertyAccess: for 'x.op(arg)' with an operation name that is not
// a keyword (e.g. the mirror operation 'eGet(f)', #31), ANTLR would otherwise prefer the property
// 'op' followed by a separate parenthesized expression '(arg)'.
navigationTargetCS
:
    operationCall              # operationNav
    | propertyAccess           # propertyNav
    | lifecyclePredicateCS     # lifecycleNav
;

// Standard OCL 'oclIsNew()' (post-block only, enforced by TypeCheckVisitor, not here): true iff the
// object exists in the post-state but has no counterpart in the pre-state.
lifecyclePredicateCS
:
    'oclIsNew' '(' ')'                                     # oclIsNewPred
;

// ============================================================================
// PRIMARY EXPRESSIONS (atomic expressions)
// ============================================================================

primaryExpCS
:
    literalExpCS               # literal
    | ifExpCS                  # conditional
    | letExpCS                 # letBinding
    | collectionLiteralExpCS   # collectionLiteral
    | typeLiteralExpCS         # typeLiteral
    | nestedExpCS              # nested
    | selfExpCS                # self
    | variableExpCS            # variable
;

literalExpCS
:
    NumberLiteralExpCS         # numberLit
    | STRING                   # stringLit
    | BooleanLiteralExpCS      # booleanLit
;

variableExpCS
:
    varName=ID
;

selfExpCS
:
    'self'
;

nestedExpCS
:
    '(' expCS+ ')'
;

// ============================================================================
// CONTROL FLOW
// ============================================================================

ifExpCS
:
    'if' condition=expCS+ 'then' thenBranch=expCS+ 'else' elseBranch=expCS+ 'endif'
;

letExpCS
:
    'let' variableDeclarations 'in' body=expCS+
;

variableDeclarations
:
    variableDeclaration (',' variableDeclaration)*
;

variableDeclaration
:
    varName=ID (':' varType=typeExpCS)? '=' varInit=expCS
;

// ============================================================================
// COLLECTION LITERALS
// ============================================================================

collectionLiteralExpCS
:
    collectionKind=collectionTypeCS '{' (arguments=collectionArguments)? '}'
;

collectionArguments
:
    collectionLiteralPartCS (',' collectionLiteralPartCS)*
;

collectionLiteralPartCS
:
    expCS ('..' expCS)?
;

typeLiteralExpCS
:
    typeLiteralCS
;

// ============================================================================
// PROPERTY ACCESS & OPERATIONS
// ============================================================================

propertyAccess
:
    propertyName=ID
;

operationCall
:
    collectionOpCS   # collectionOperation
    | stringOpCS     # stringOperation
    | iteratorOpCS   # iteratorOperation
    | typeOpCS       # typeOperation
    | unknownOpCS    # unknownOperation
    // Fallback: no-arg operation called with arguments — e.g. allInstances(B), size(x)
    | op=('allInstances'|'allDirectInstances'|'allIndirectInstances'
         |'size'|'isEmpty'|'notEmpty'|'first'|'last'|'reverse'
         |'asSet'|'asBag'|'asSequence'|'asOrderedSet'|'lift'
         |'abs'|'floor'|'ceiling'|'round')
      '(' args+=expCS (',' args+=expCS)* ')'              # noArgOpWithArgs
    // Fallback: ANY operation keyword used without parentheses — e.g. .notEmpty, .select, .concat
    | op=('size'|'isEmpty'|'notEmpty'|'first'|'last'|'reverse'
         |'asSet'|'asBag'|'asSequence'|'asOrderedSet'|'lift'
         |'abs'|'floor'|'ceiling'|'round'|'allInstances'|'allDirectInstances'|'allIndirectInstances'
         |'select'|'reject'|'exists'|'forAll'|'collect'|'collectNested'
         |'one'|'any'|'isUnique'|'sortedBy'|'iterate'|'closure'
         |'oclIsKindOf'|'oclIsTypeOf'|'oclAsType'|'oclIsIndirectKindOf'
         |'includes'|'excludes'|'includesAll'|'excludesAll'
         |'including'|'excluding'|'union'|'intersection'|'symmetricDifference'
         |'indexOf'|'at'|'append'|'prepend'|'insertAt'|'subSequence'
         |'concat'|'substring'|'length'|'toLower'|'toUpper'
         |'toInteger'|'toReal'|'matches'|'equalsIgnoreCase'
         |'substituteAll'|'substituteFirst'|'tokenize'|'characters'
         |'flatten'|'sum'|'min'|'max'|'avg'|'count'
         |'div'|'mod'|'indexOf')  # opMissingParens
;

// Catch-all for unknown operation calls — produces a precise "Unknown operation" diagnostic
// instead of a cryptic syntax error on the closing parenthesis.
unknownOpCS
:
    opName=ID '(' (args+=expCS (',' args+=expCS)*)? ')'
;

// ============================================================================
// COLLECTION OPERATIONS
// ============================================================================

collectionOpCS
:
    'including' '(' arg=expCS ')'                                          # includingOp
    | 'excluding' '(' arg=expCS ')'                                        # excludingOp
    | 'includes' '(' arg=expCS ')'                                         # includesOp
    | 'excludes' '(' arg=expCS ')'                                         # excludesOp
    | 'includesAll' '(' arg=expCS ')'                                      # includesAllOp
    | 'excludesAll' '(' arg=expCS ')'                                      # excludesAllOp
    | 'count' '(' arg=expCS ')'                                            # countOp
    | 'flatten' '(' ')'                                                    # flattenOp
    | 'union' '(' arg=expCS ')'                                            # unionOp
    | 'intersection' '(' arg=expCS ')'                                     # intersectionOp
    | 'symmetricDifference' '(' arg=expCS ')'                              # symmetricDifferenceOp
    | 'append' '(' arg=expCS ')'                                           # appendOp
    | 'prepend' '(' arg=expCS ')'                                          # prependOp
    | 'insertAt' '(' index=expCS ',' arg=expCS ')'                        # insertAtOp
    | 'subSequence' '(' start=expCS ',' end=expCS ')'                     # subSequenceOp
    | 'at' '(' index=expCS ')'                                             # atOp
    | 'sum' '(' ')'                                                        # sumOp
    | 'max' '(' ')'                                                        # maxOp
    | 'min' '(' ')'                                                        # minOp
    | 'avg' '(' ')'                                                        # avgOp
    | 'abs' '(' ')'                                                        # absOp
    | 'floor' '(' ')'                                                      # floorOp
    | 'ceil' '(' ')'                                                       # ceilOp
    | 'ceiling' '(' ')'                                                    # ceilingOp
    | 'round' '(' ')'                                                      # roundOp
    | 'div' '(' arg=expCS ')'                                              # divOp
    | 'mod' '(' arg=expCS ')'                                              # modOp
    | 'lift' '(' ')'                                                       # liftOp
    | 'size' '(' ')'                                                       # sizeOp
    | 'isEmpty' '(' ')'                                                    # isEmptyOp
    | 'notEmpty' '(' ')'                                                   # notEmptyOp
    | 'first' '(' ')'                                                      # firstOp
    | 'last' '(' ')'                                                       # lastOp
    | 'reverse' '(' ')'                                                    # reverseOp
    | 'allInstances' '(' ')'                                               # allInstancesOp
    | 'allDirectInstances' '(' ')'                                         # allDirectInstancesOp
    | 'allIndirectInstances' '(' ')'                                       # allIndirectInstancesOp
    | 'asSet' '(' ')'                                                      # asSetOp
    | 'asBag' '(' ')'                                                      # asBagOp
    | 'asSequence' '(' ')'                                                 # asSequenceOp
    | 'asOrderedSet' '(' ')'                                               # asOrderedSetOp
;

// ============================================================================
// ITERATOR OPERATIONS
// ============================================================================

iteratorOpCS
:
    'select' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                  # selectOp
    | 'reject' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                  # rejectOp
    | 'collect' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                 # collectOp
    | 'forAll' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                  # forAllOp
    | 'exists' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                  # existsOp
    | 'one' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                     # oneOp
    | 'any' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                     # anyOp
    | 'isUnique' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                # isUniqueOp
    | 'sortedBy' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                # sortedByOp
    | 'collectNested' '(' iteratorVars=iteratorVarList '|' body=expCS ')'           # collectNestedOp
    | 'closure' '(' iteratorVars=iteratorVarList '|' body=expCS ')'                 # closureOp
    | 'iterate' '(' iterateVarSpec '|' body=expCS ')'                               # iterateOp
    // Fallback: iterator keyword used without '| body' — caught for better error reporting
    | op=('select'|'reject'|'exists'|'forAll'|'collect'|'one'|'any'|'isUnique'|'sortedBy'|'collectNested'|'closure') '(' iteratorVars=iteratorVarList ')'  # iteratorMissingBody
;

// iterate(elem; acc : Type = initExpr | body)
iterateVarSpec
:
    iterVar=ID ';' accVar=ID (':' accType=typeExpCS)? '=' accInit=expCS
;

iteratorVarList
:
    ID (',' ID)*
;

// ============================================================================
// STRING OPERATIONS
// ============================================================================

stringOpCS
:
    'concat' '(' arg=expCS ')'                                             # concatOp
    | 'length' '(' ')'   # lengthOp
    | 'substring' '(' start=expCS ',' end=expCS ')'                       # substringOp
    | 'toUpper' '(' ')'                                                    # toUpperOp
    | 'toLower' '(' ')'                                                    # toLowerOp
    | 'indexOf' '(' arg=expCS ')'                                          # indexOfOp
    | 'equalsIgnoreCase' '(' arg=expCS ')'                                 # equalsIgnoreCaseOp
    | 'toInteger' '(' ')'                                                  # toIntegerOp
    | 'toReal' '(' ')'                                                     # toRealOp
    | 'characters' '(' ')'                                                 # charactersOp
    | 'matches' '(' arg=expCS ')'                                          # matchesOp
    | 'substituteAll' '(' pattern=expCS ',' replacement=expCS ')'         # substituteAllOp
    | 'substituteFirst' '(' pattern=expCS ',' replacement=expCS ')'       # substituteFirstOp
    | 'tokenize' '(' arg=expCS ')'                                         # tokenizeOp
;

// ============================================================================
// TYPE OPERATIONS
// ============================================================================

typeOpCS
:
    'oclIsKindOf' '(' type=typeExpCS ')'    # oclIsKindOfOp
    | 'oclIsIndirectKindOf' '(' type=typeExpCS ')'  # oclIsIndirectKindOfOp
    | 'oclIsTypeOf' '(' type=typeExpCS ')'  # oclIsTypeOfOp
    | 'oclAsType' '(' type=typeExpCS ')'    # oclAsTypeOp
;

// ============================================================================
// LEXER
// ============================================================================

NumberLiteralExpCS
:
    INT ('.' INT)? (('e'|'E') ('+'|'-')? INT)?
;

BooleanLiteralExpCS
:
    'true' | 'false'
;

ID
:
    [a-zA-Z_][a-zA-Z0-9_]*
;

STRING
:
    UnterminatedStringLiteral '"'
;

UnterminatedStringLiteral
:
    '"' (~["\\\r\n] | '\\' (. | EOF))*
;

// Any sequence of 2+ arithmetic/comparison operator characters that is not a
// valid MultiModelOCL operator. Defined as a single lexer token so the parser can
// produce a precise "Invalid operator" diagnostic instead of a cascading error.
//
// OpChar excludes '=' and '!' so that '<=', '>=', '==', '!=' are not consumed.
// '--' is intentionally excluded: it starts a line comment in OCL.
// Maximal munch guarantees that '+-+', '++', '**', '<>', ... are all caught.
INVALID_OP_SEQ : OpChar OpChar+ ;
fragment OpChar : [+\-*/<>] ;

// Three or more consecutive '=' signs (e.g. ===, ====, =======).
// Defined before '==' so maximal munch picks this over '==' + '='.
MULTI_EQ : '==' '='+ ;

fragment DIGIT: [0-9];
INT: DIGIT+;

WS: [ \t\n\r]+ -> skip;
COMMENT: '--' .*? '\n' -> skip;

onespace: ONESPACE;
ONESPACE: ' ';