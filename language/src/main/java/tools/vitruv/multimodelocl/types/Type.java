package tools.vitruv.multimodelocl.types;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EcorePackage;

/**
 * Represents a type in the OCL type system.
 *
 * <p>Implements OCL semantics where "everything is a collection" - even primitive values have
 * implicit SINGLETON multiplicity. The type system supports:
 *
 * <ul>
 *   <li>Primitive types (INTEGER, STRING, BOOLEAN, DOUBLE) with implicit singleton multiplicity
 *   <li>Collection types created via factory methods (set(), sequence(), bag(), orderedSet())
 *   <li>Optional types (?T?) replacing OCL's null concept
 *   <li>Metaclass types (EClass references) for cross-metamodel constraints in OCL
 * </ul>
 *
 * <p>This is the base Type AST node produced during Pass 2 (Type Checking) of the compiler. Each
 * parsed expression node receives a Type annotation stored in the nodeTypes map.
 *
 * @see "TypeCheckVisitor: produces Type annotations for parsed expressions"
 * @see Multiplicity for OCL multiplicity semantics
 * @see MetaclassType for metamodel integration
 */
public abstract class Type {

  /**
   * Collection kind enumeration for type checking and evaluation.
   *
   * <p>Maps to OCL multiplicity properties:
   *
   * <ul>
   *   <li>SET: unordered, unique elements {T}
   *   <li>SEQUENCE: ordered, duplicates allowed [T]
   *   <li>BAG: unordered, duplicates allowed {{T}}
   *   <li>ORDERED_SET: ordered, unique elements &lt;T&gt;
   * </ul>
   */
  public enum CollectionKind {
    SET,
    SEQUENCE,
    BAG,
    ORDERED_SET
  }

  /**
   * Error type that conforms to all types to prevent cascading type errors. Used when type checking
   * fails to allow compilation to continue.
   */
  public static final Type ERROR = new ErrorType();

  /** Primitive Integer type with implicit SINGLETON multiplicity. */
  public static final Type INTEGER = new IntegerType();

  /** Primitive Boolean type with implicit SINGLETON multiplicity. */
  public static final Type BOOLEAN = new BooleanType();

  /** Primitive Double type with implicit SINGLETON multiplicity. */
  public static final Type DOUBLE = new DoubleType();

  /** Primitive String type with implicit SINGLETON multiplicity. */
  public static final Type STRING = new StringType();

  /** Primitive Float type with implicit SINGLETON multiplicity. */
  public static final Type FLOAT = new FloatType();

  /** Top type in the type hierarchy - all types conform to ANY. */
  public static final Type ANY = new AnyType();

  /**
   * The type of values whose type is only known at runtime, e.g. the result of the mirror operation
   * {@code eGet(f)} (#31): depending on {@code f} it holds data values or model elements.
   *
   * <p>Unlike the lenient {@link #ANY}, nothing type-dependent is allowed on it: it conforms only
   * to itself and {@code ANY}, and the type checker requires an explicit cast ({@code
   * oclAsType(T)}) before any type-dependent use.
   */
  public static final Type UNKNOWN = new UnknownType();

  /**
   * Sentinel value for an unbounded upper cardinality bound (OCL's {@code *}).
   *
   * <p>Matches EMF's {@code EStructuralFeature.getUpperBound()} convention so bounds read from
   * metamodel features can be passed through without translation.
   */
  public static final int UNBOUNDED = -1;

  // ==================== Factory Methods ====================

  /**
   * Creates a Set type {T} with unordered, unique elements.
   *
   * <p>Example: {@code set(INTEGER)} produces Set{Integer}
   *
   * @param elementType The type of elements in the set
   * @return A collection type with SET multiplicity
   */
  public static Type set(Type elementType) {
    return new CollectionType(elementType, Multiplicity.SET);
  }

  /**
   * Creates a Set type {T} with explicit cardinality bounds.
   *
   * @param elementType The type of elements in the set
   * @param lowerBound minimum number of elements (0 if unknown)
   * @param upperBound maximum number of elements, or {@link #UNBOUNDED}
   * @return A collection type with SET multiplicity and the given bounds
   */
  public static Type set(Type elementType, int lowerBound, int upperBound) {
    return new CollectionType(elementType, Multiplicity.SET, lowerBound, upperBound);
  }

  /**
   * Creates a Bag type {{T}} with unordered elements allowing duplicates.
   *
   * <p>Example: {@code bag(STRING)} produces Bag{{String}}
   *
   * @param elementType The type of elements in the bag
   * @return A collection type with BAG multiplicity
   */
  public static Type bag(Type elementType) {
    return new CollectionType(elementType, Multiplicity.BAG);
  }

  /**
   * Creates a Bag type {{T}} with explicit cardinality bounds.
   *
   * @param elementType The type of elements in the bag
   * @param lowerBound minimum number of elements (0 if unknown)
   * @param upperBound maximum number of elements, or {@link #UNBOUNDED}
   * @return A collection type with BAG multiplicity and the given bounds
   */
  public static Type bag(Type elementType, int lowerBound, int upperBound) {
    return new CollectionType(elementType, Multiplicity.BAG, lowerBound, upperBound);
  }

  /**
   * Creates an OrderedSet type &lt;T&gt; with ordered, unique elements.
   *
   * <p>Example: {@code orderedSet(BOOLEAN)} produces OrderedSet&lt;Boolean&gt;
   *
   * @param elementType The type of elements in the ordered set
   * @return A collection type with ORDERED_SET multiplicity
   */
  public static Type orderedSet(Type elementType) {
    return new CollectionType(elementType, Multiplicity.ORDERED_SET);
  }

  /**
   * Creates an OrderedSet type &lt;T&gt; with explicit cardinality bounds.
   *
   * @param elementType The type of elements in the ordered set
   * @param lowerBound minimum number of elements (0 if unknown)
   * @param upperBound maximum number of elements, or {@link #UNBOUNDED}
   * @return A collection type with ORDERED_SET multiplicity and the given bounds
   */
  public static Type orderedSet(Type elementType, int lowerBound, int upperBound) {
    return new CollectionType(elementType, Multiplicity.ORDERED_SET, lowerBound, upperBound);
  }

  /**
   * Result type of {@code sortedBy} on a receiver of type {@code receiverType}, as in the OCL
   * standard: a non-unique collection (Bag, Sequence) keeps its duplicates and yields a {@code
   * Sequence}; every other receiver (Set, OrderedSet, singleton, optional) yields an {@code
   * OrderedSet}.
   *
   * @param receiverType the receiver type
   * @return {@code Sequence<T>} or {@code OrderedSet<T>} of the receiver's element type
   */
  public static Type sortedByResult(Type receiverType) {
    Type elementType = receiverType.getElementType();
    boolean keepsDuplicates = receiverType.isCollection() && !receiverType.isUnique();
    return keepsDuplicates ? sequence(elementType) : orderedSet(elementType);
  }

  private static final String BOOLEAN_NAME = "Boolean";
  private static final String INTEGER_NAME = "Integer";
  private static final String STRING_NAME = "String";

  /**
   * Maps a primitive type keyword of the grammar ({@code primitiveTypeCS}) to its type.
   *
   * <p>{@code ID} and {@code UnlimitedNatural} are keywords, so they only ever reach this table,
   * never {@link #fromPrimitiveTypeName}.
   *
   * @param keyword the keyword text, e.g. {@code "Real"}
   * @return the primitive type, or {@code null} if {@code keyword} is not a primitive keyword
   */
  public static Type fromPrimitiveKeyword(String keyword) {
    return switch (keyword) {
      case BOOLEAN_NAME -> BOOLEAN;
      case INTEGER_NAME, "UnlimitedNatural" -> INTEGER;
      case "Real" -> DOUBLE;
      case STRING_NAME, "ID" -> STRING;
      case "OclAny" -> ANY;
      default -> null;
    };
  }

  /**
   * Maps a primitive type written as a type name ({@code typeNameExpCS}, or a name looked up in the
   * symbol table) to its type. Besides the keyword spellings this accepts {@code Double} and {@code
   * Float}, which are ordinary identifiers in the grammar. {@code ID} and {@code UnlimitedNatural}
   * are deliberately absent: here they would shadow metaclasses of that name.
   *
   * @param name the type name, e.g. {@code "Double"}
   * @return the primitive type, or {@code null} if {@code name} names no primitive type
   */
  public static Type fromPrimitiveTypeName(String name) {
    return switch (name) {
      case INTEGER_NAME -> INTEGER;
      case "Double", "Real" -> DOUBLE;
      case "Float" -> FLOAT;
      case STRING_NAME -> STRING;
      case BOOLEAN_NAME -> BOOLEAN;
      case "OclAny" -> ANY;
      default -> null;
    };
  }

  /**
   * Creates a Sequence type [T] with ordered elements allowing duplicates.
   *
   * <p>Example: {@code sequence(INTEGER)} produces Sequence[Integer]
   *
   * @param elementType The type of elements in the sequence
   * @return A collection type with SEQUENCE multiplicity
   */
  public static Type sequence(Type elementType) {
    return new CollectionType(elementType, Multiplicity.SEQUENCE);
  }

  /**
   * Creates a Sequence type [T] with explicit cardinality bounds.
   *
   * @param elementType The type of elements in the sequence
   * @param lowerBound minimum number of elements (0 if unknown)
   * @param upperBound maximum number of elements, or {@link #UNBOUNDED}
   * @return A collection type with SEQUENCE multiplicity and the given bounds
   */
  public static Type sequence(Type elementType, int lowerBound, int upperBound) {
    return new CollectionType(elementType, Multiplicity.SEQUENCE, lowerBound, upperBound);
  }

  /**
   * Creates an Optional type ?T? that may contain zero or one element.
   *
   * <p>Replaces OCL's null concept with an explicit optional type, making the type system
   * null-safe. An empty optional [] represents "no value" instead of null.
   *
   * <p>Example: {@code optional(STRING)} produces Optional?String?
   *
   * @param elementType The type of the optional element
   * @return A collection type with OPTIONAL multiplicity
   */
  public static Type optional(Type elementType) {
    return new CollectionType(elementType, Multiplicity.OPTIONAL);
  }

  /**
   * Creates a Singleton type !T! wrapping exactly one element.
   *
   * <p>Usually not needed explicitly as primitive types already have implicit singleton
   * multiplicity. Use when explicit singleton wrapping is semantically important.
   *
   * <p>Example: {@code singleton(INTEGER)} produces Singleton!Integer!
   *
   * @param elementType The type of the singleton element
   * @return A collection type with SINGLETON multiplicity
   */
  public static Type singleton(Type elementType) {
    return new CollectionType(elementType, Multiplicity.SINGLETON);
  }

  /**
   * Creates a Metaclass type for metamodel elements.
   *
   * <p>Used in cross-metamodel constraints where the ~ operator accesses instances from other
   * loaded metamodels. The EClass represents a metaclass from a loaded EMF metamodel.
   *
   * <p>Example: For a Spacecraft EClass, produces type "spacemissionmodel::Spacecraft"
   *
   * @param eClass The EClass from the EMF metamodel
   * @return A metaclass type wrapping the EClass
   */
  public static Type metaclassType(EClass eClass) {
    return new MetaclassType(eClass);
  }

  /**
   * Creates the type {@code Mirror(T)} of a mirror of a model element of type {@code T} (see {@link
   * MirrorType}). A singleton {@code ¡T!} is unwrapped to {@code T} first.
   *
   * <p>Example: {@code mirror(comp::Port)} produces {@code Mirror(comp::Port)}
   *
   * @param mirroredType the type of the mirrored model element
   * @return the mirror type
   */
  public static Type mirror(Type mirroredType) {
    Type element =
        mirroredType.isSingleton() && mirroredType.isExplicitCollectionType()
            ? mirroredType.getElementType()
            : mirroredType;
    return new MirrorType(element);
  }

  // ==================== OCL Multiplicity Support ====================

  /**
   * Returns the multiplicity of this type.
   *
   * <p>Overridden by CollectionType to return its explicit multiplicity.
   *
   * @return The multiplicity of this type (default: SINGLETON)
   */
  public Multiplicity getMultiplicity() {
    return Multiplicity.SINGLETON;
  }

  /**
   * Returns the minimum cardinality of this type.
   *
   * <p>Overridden by CollectionType to return its explicit lower bound.
   *
   * @return the lower bound (default: 1, matching implicit SINGLETON multiplicity)
   */
  public int getLowerBound() {
    return 1;
  }

  /**
   * Returns the maximum cardinality of this type.
   *
   * <p>Overridden by CollectionType to return its explicit upper bound.
   *
   * @return the upper bound (default: 1, matching implicit SINGLETON multiplicity)
   */
  public int getUpperBound() {
    return 1;
  }

  /**
   * Returns the element type of this type.
   *
   * <p>For primitive types, returns self (the element type of Integer is Integer). For collection
   * types, returns the wrapped element type.
   *
   * <p>Example: For Set{Integer}, returns INTEGER
   *
   * @return The element type (default: this)
   */
  public Type getElementType() {
    return this;
  }

  /**
   * Checks if this type is a collection (SET, SEQUENCE, BAG, or ORDERED_SET multiplicity).
   *
   * <p>Returns false for SINGLETON and OPTIONAL multiplicities.
   *
   * @return true if this type represents a multi-valued collection
   */
  public boolean isCollection() {
    return getMultiplicity().isCollection();
  }

  /**
   * Checks if this type has optional multiplicity (?T?).
   *
   * <p>Optional types can contain zero or one element, replacing null in standard OCL.
   *
   * @return true if this type is optional
   */
  public boolean isOptional() {
    return getMultiplicity() == Multiplicity.OPTIONAL;
  }

  /**
   * Checks if this type has singleton multiplicity (!T!).
   *
   * <p>All primitive types return true. Collection types only return true if explicitly wrapped
   * with SINGLETON multiplicity.
   *
   * @return true if this type is a singleton
   */
  public boolean isSingleton() {
    return getMultiplicity() == Multiplicity.SINGLETON;
  }

  /**
   * Returns true only for explicit {@link CollectionType} wrappers (Set, Bag, Sequence, OrderedSet,
   * Singleton ¡T!, Optional ¿T?).
   *
   * <p>Raw primitive types (INTEGER, BOOLEAN, STRING, FLOAT, DOUBLE) return {@code false} even
   * though they technically have SINGLETON multiplicity. Use this instead of {@link #isSingleton()}
   * when checking whether collection operations are valid on the receiver.
   */
  public boolean isExplicitCollectionType() {
    return false;
  }

  /**
   * Checks if this is the ERROR type.
   *
   * <p>Used to suppress cascading type errors during compilation.
   *
   * @return true if this is an error type
   */
  public boolean isError() {
    return this == ERROR;
  }

  /**
   * Checks if this type represents a metamodel class (EClass wrapper).
   *
   * <p>Metaclass types are used for cross-metamodel constraints
   *
   * @return true if this is a metaclass type
   */
  public boolean isMetaclassType() {
    return this instanceof MetaclassType;
  }

  /**
   * Returns the underlying EClass if this is a metaclass type.
   *
   * <p>Used to access metamodel information during type checking and evaluation of cross-metamodel
   * constraints.
   *
   * @return The EClass, or null if not a metaclass type
   */
  public EClass getEClass() {
    if (this instanceof MetaclassType meta) {
      return meta.eClass;
    }
    return null;
  }

  /**
   * Checks if this type is a mirror type {@code Mirror(T)} (see {@link MirrorType}).
   *
   * @return true if this is a mirror type
   */
  public boolean isMirrorType() {
    return this instanceof MirrorType;
  }

  /**
   * Returns the mirrored type {@code T} if this is a mirror type {@code Mirror(T)}.
   *
   * @return the mirrored type, or null if this is not a mirror type
   */
  public Type getMirroredType() {
    return null;
  }

  /**
   * Checks if values of this type have a statically unknown type: {@link #UNKNOWN}, or a singleton,
   * optional or collection of it.
   *
   * @return true if the member type is {@link #UNKNOWN}
   */
  public boolean isUnknownValued() {
    return this == UNKNOWN || this instanceof CollectionType && getElementType() == UNKNOWN;
  }

  // ==================== Type Conformance ====================

  /**
   * Checks if this type conforms to (is a subtype of) another type.
   *
   * <p>Implements OCL type conformance rules:
   *
   * <ul>
   *   <li>All types conform to ANY
   *   <li>ERROR conforms to everything (to prevent cascading errors)
   *   <li>Primitive types conform to themselves
   *   <li>Singleton !T! conforms to T
   *   <li>Collection conformance requires element type conformance and multiplicity conformance
   *   <li>Metaclass types use EClass inheritance hierarchy
   * </ul>
   *
   * @param other The supertype to check conformance against
   * @return true if this type can be used where other is expected
   */
  public abstract boolean isConformantTo(Type other);

  /**
   * Returns the string representation of this type.
   *
   * <ul>
   *   <li>Primitives: "Integer", "String", "Boolean", "Double"
   *   <li>Sets: "Set{T}"
   *   <li>Sequences: "Sequence[T]"
   *   <li>Bags: "Bag{{T}}"
   *   <li>OrderedSets: "OrderedSet&lt;T&gt;"
   *   <li>Optionals: "Optional?T?"
   *   <li>Singletons: "Singleton!T!"
   *   <li>Metaclasses: "packageName::ClassName"
   * </ul>
   *
   * @return Type name
   */
  public abstract String getTypeName();

  /**
   * Returns the type name (delegates to getTypeName()).
   *
   * @return String representation of this type
   */
  @Override
  public String toString() {
    return getTypeName();
  }

  // ==================== Primitive Type Implementations ====================

  /**
   * Error type implementation - conforms to everything to prevent cascading errors.
   *
   * <p>When type checking encounters an error (undefined variable, type mismatch, etc.), ERROR is
   * used to annotate the node so compilation can continue without propagating the same error to
   * parent expressions.
   */
  private static class ErrorType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      return true;
    }

    @Override
    public String getTypeName() {
      return "ERROR";
    }
  }

  /**
   * Integer type implementation with implicit SINGLETON multiplicity.
   *
   * <p>Represents OCL integer literals and arithmetic operation results. Conforms to Integer, Any,
   * and singleton Integer types.
   */
  private static class IntegerType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == INTEGER) {
        return true;
      }
      if (other == FLOAT) {
        return true;
      }
      if (other == DOUBLE) {
        return true;
      }
      if (other == ERROR) {
        return true;
      }
      return other == ANY;
    }

    @Override
    public String getTypeName() {
      return INTEGER_NAME;
    }
  }

  /**
   * Boolean type implementation with implicit SINGLETON multiplicity.
   *
   * <p>Represents OCL boolean literals and logical operation results. Used for control flow
   * (if-then-else) and iterator operation guards (forAll, exists).
   */
  private static class BooleanType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == BOOLEAN) {
        return true;
      }
      if (other == ERROR) {
        return true;
      }
      if (other == ANY) {
        return true;
      }

      // Singleton !bool! conforms to base bool
      if (other.isSingleton() && other.getElementType() == BOOLEAN) {
        return true;
      }

      return other.getElementType() == BOOLEAN;
    }

    @Override
    public String getTypeName() {
      return BOOLEAN_NAME;
    }
  }

  /**
   * Double type implementation with implicit SINGLETON multiplicity.
   *
   * <p>Represents OCL floating-point literals and decimal arithmetic results.
   */
  private static class DoubleType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == DOUBLE) {
        return true;
      }
      if (other == ERROR) {
        return true;
      }
      if (other == ANY) {
        return true;
      }
      if (other == FLOAT) {
        return true;
      }

      return other.getElementType() == DOUBLE;
    }

    @Override
    public String getTypeName() {
      return "Double";
    }
  }

  /**
   * Float type implementation with implicit SINGLETON multiplicity.
   *
   * <p>Represents EFloat attributes from EMF metamodels (e.g., Coordinate.x). Conforms to Double.
   * Like Double it does not conform to Integer: a real value is not a valid Integer.
   */
  private static class FloatType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == FLOAT) {
        return true;
      }
      if (other == DOUBLE) {
        return true;
      }
      if (other == ERROR) {
        return true;
      }
      if (other == ANY) {
        return true;
      }

      if (other.isSingleton() && other.getElementType() == FLOAT) {
        return true;
      }
      if (other.getElementType() == FLOAT) {
        return true;
      }
      return other.getElementType() == DOUBLE;
    }

    @Override
    public String getTypeName() {
      return "Float";
    }
  }

  /**
   * String type implementation with implicit SINGLETON multiplicity.
   *
   * <p>Represents OCL string literals and string operation results. Supports concatenation,
   * substring, size, and other string operations.
   */
  private static class StringType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == STRING) {
        return true;
      }
      if (other == ERROR) {
        return true;
      }
      if (other == ANY) {
        return true;
      }

      return other.getElementType() == STRING;
    }

    @Override
    public String getTypeName() {
      return STRING_NAME;
    }
  }

  /**
   * Any type implementation - top of the type hierarchy.
   *
   * <p>All types conform to Any. Used as a fallback when no more specific common supertype exists
   * (e.g., if-then-else with incompatible branches).
   */
  private static class AnyType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      if (other == ERROR) {
        return true;
      }
      return other == ANY;
    }

    @Override
    public String getTypeName() {
      return "Any";
    }
  }

  /** Statically unknown type, see {@link #UNKNOWN}. */
  private static class UnknownType extends Type {
    @Override
    public boolean isConformantTo(Type other) {
      return other == ERROR || other == ANY || other == UNKNOWN;
    }

    @Override
    public String getTypeName() {
      return "Unknown";
    }
  }

  // ==================== Metaclass Type Implementation ====================

  /**
   * Metaclass type representing an EClass from a metamodel.
   *
   * <p>Used for cross-metamodel consistency checking with the ~ operator. The EClass reference
   * provides access to the metamodel's type hierarchy for conformance checking based on EClass
   * inheritance.
   *
   * <p>Example: In a constraint involving Spacecraft and Satellite types, MetaclassType wraps the
   * corresponding EClass objects to enable type checking across metamodel boundaries.
   */
  private static class MetaclassType extends Type {
    private final EClass eClass;

    private MetaclassType(EClass eClass) {
      this.eClass = eClass;
    }

    @Override
    public boolean isExplicitCollectionType() {
      return true; // metaclass instances are implicitly singleton collections (¡T!)
    }

    @Override
    public boolean isConformantTo(Type other) {
      if (other == ERROR || other == ANY) {
        return true;
      }

      // Singleton metaclass conforms to base metaclass
      if (other.isSingleton() && other.getElementType() instanceof MetaclassType otherMeta) {
        return conformsToEClass(otherMeta.eClass);
      }

      if (other instanceof MetaclassType otherMeta) {
        return conformsToEClass(otherMeta.eClass);
      }

      return false;
    }

    /**
     * EClass inheritance: this conforms to {@code target} if it is the same class or a supertype.
     * Every model element is an {@code ecore::EObject}, although EMF does not list {@code EObject}
     * among the supertypes of a class.
     */
    private boolean conformsToEClass(EClass target) {
      if (UnionClasses.isUnion(this.eClass) && !this.eClass.equals(target)) {
        // self of a context list {A, B} (#34) is one of the members
        return UnionClasses.members(this.eClass).stream()
            .allMatch(m -> new MetaclassType(m).conformsToEClass(target));
      }
      return target == EcorePackage.Literals.EOBJECT
          || target.isSuperTypeOf(this.eClass)
          || this.eClass.equals(target);
    }

    @Override
    public String getTypeName() {
      if (UnionClasses.isUnion(eClass)) {
        return UnionClasses.name(eClass); // the member names in braces
      }
      return eClass.getEPackage().getName() + "::" + eClass.getName();
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (!(obj instanceof MetaclassType other)) {
        return false;
      }
      return eClass.equals(other.eClass);
    }

    @Override
    public int hashCode() {
      return eClass.hashCode();
    }
  }

  // ==================== Collection Type Implementation ====================

  /**
   * Collection type with explicit multiplicity.
   *
   * <p>Represents OCL collection types with different ordering and uniqueness properties:
   *
   * <ul>
   *   <li>Set{T} - unordered, unique
   *   <li>Sequence[T] - ordered, duplicates allowed
   *   <li>Bag{{T}} - unordered, duplicates allowed
   *   <li>OrderedSet&lt;T&gt; - ordered, unique
   *   <li>Optional?T? - zero or one element (replaces null)
   *   <li>Singleton!T! - exactly one element
   * </ul>
   *
   * <p>Collection operations (select, reject, collect, etc.) preserve or transform these
   * multiplicities according to OCL semantics.
   */
  private static class CollectionType extends Type {
    private final Type elementType;
    private final Multiplicity multiplicity;
    private final int lowerBound;
    private final int upperBound;

    public CollectionType(Type elementType, Multiplicity multiplicity) {
      this(
          elementType,
          multiplicity,
          defaultLowerBound(multiplicity),
          defaultUpperBound(multiplicity));
    }

    public CollectionType(
        Type elementType, Multiplicity multiplicity, int lowerBound, int upperBound) {
      this.elementType = elementType;
      this.multiplicity = multiplicity;
      this.lowerBound = lowerBound;
      this.upperBound = upperBound;
    }

    /** Default lower bound for a multiplicity that was not given explicit bounds. */
    private static int defaultLowerBound(Multiplicity multiplicity) {
      return multiplicity == Multiplicity.SINGLETON ? 1 : 0;
    }

    /** Default upper bound for a multiplicity that was not given explicit bounds. */
    private static int defaultUpperBound(Multiplicity multiplicity) {
      return (multiplicity == Multiplicity.SINGLETON || multiplicity == Multiplicity.OPTIONAL)
          ? 1
          : UNBOUNDED;
    }

    @Override
    public boolean isExplicitCollectionType() {
      return true;
    }

    @Override
    public Multiplicity getMultiplicity() {
      return multiplicity;
    }

    @Override
    public int getLowerBound() {
      return lowerBound;
    }

    @Override
    public int getUpperBound() {
      return upperBound;
    }

    @Override
    public Type getElementType() {
      return elementType;
    }

    @Override
    public boolean isConformantTo(Type other) {
      if (other == ERROR) {
        return true;
      }
      if (other == ANY) {
        return true;
      }

      // ── Singleton unwrapping rules ──────────────────────────────────────────
      // 1. Singleton!T! conforms to its bare element type T
      //    e.g.: !Integer! conforms to Integer
      if (this.isSingleton() && this.elementType.isConformantTo(other)) {
        return true;
      }

      // 2. Singleton!Metaclass! conforms to Metaclass (without wrapping)
      if (this.isSingleton() && other.isMetaclassType() && this.elementType.isMetaclassType()) {
        // delegate to MetaclassType's own conformance (handles inheritance)
        return this.elementType.isConformantTo(other);
      }

      // ── Collection-to-collection conformance ────────────────────────────────
      if (other instanceof CollectionType otherColl) {
        if (!this.elementType.isConformantTo(otherColl.elementType)) {
          return false;
        }
        return this.multiplicity.isConformantTo(otherColl.multiplicity);
      }

      return false;
    }

    @Override
    public String getTypeName() {
      return multiplicity.getSymbol() + elementType.getTypeName() + multiplicity.getClosingSymbol();
    }

    /**
     * Returns the collection kind for this type.
     *
     * <p>Maps multiplicity to CollectionKind enum used in evaluation phase. Returns null for
     * SINGLETON and OPTIONAL multiplicities.
     *
     * @return The collection kind, or null if not a multi-valued collection
     */
    @Override
    public CollectionKind getCollectionKind() {
      return switch (multiplicity) {
        case SET -> CollectionKind.SET;
        case SEQUENCE -> CollectionKind.SEQUENCE;
        case BAG -> CollectionKind.BAG;
        case ORDERED_SET -> CollectionKind.ORDERED_SET;
        default -> null;
      };
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (!(obj instanceof CollectionType other)) {
        return false;
      }
      return elementType.equals(other.elementType) && multiplicity == other.multiplicity;
    }

    @Override
    public int hashCode() {
      return 31 * elementType.hashCode() + multiplicity.hashCode();
    }
  }

  /**
   * Checks if this type represents a unique collection (Set, OrderedSet).
   *
   * <p>In OCL multiplicity theory, this corresponds to μ = u (unique property). Unique collections
   * do not allow duplicate elements.
   *
   * @return true if this is a Set or OrderedSet type
   */
  public boolean isUnique() {
    return getMultiplicity().isUnique();
  }

  /**
   * Checks if this type represents an ordered collection (Sequence, OrderedSet).
   *
   * <p>In OCL multiplicity theory, this corresponds to μ = o (ordered property). Ordered
   * collections maintain element insertion order and support indexing.
   *
   * @return true if this is a Sequence or OrderedSet type
   */
  public boolean isOrdered() {
    return getMultiplicity().isOrdered();
  }

  /**
   * Returns the collection kind if this is a collection type.
   *
   * <p>Used during evaluation to determine which collection implementation (HashSet, ArrayList,
   * etc.) to use for runtime values.
   *
   * @return The collection kind, or null if not a collection
   */
  public CollectionKind getCollectionKind() {
    if (this instanceof CollectionType collType) {
      return collType.getCollectionKind();
    }
    return null;
  }

  /**
   * Computes the common supertype of two types.
   *
   * <p>Used in type inference for expressions with multiple branches where a single result type is
   * needed (e.g., if-then-else, collection literals with mixed element types).
   *
   * <p>Algorithm:
   *
   * <ul>
   *   <li>If types are equal, return that type
   *   <li>If either is ERROR, return ERROR (error propagation)
   *   <li>For different primitive types, return ANY
   *   <li>For collections, compute element supertype and combine multiplicities:
   *       <ul>
   *         <li>Both unique + both ordered → OrderedSet
   *         <li>Both unique → Set
   *         <li>Both ordered → Sequence
   *         <li>Otherwise → Bag
   *       </ul>
   *   <li>For mixed collection/non-collection, return Bag{Any}
   *   <li>Default fallback: ANY
   * </ul>
   *
   * @param t1 First type
   * @param t2 Second type
   * @return The least common supertype of t1 and t2
   */
  @SuppressWarnings("java:S3776")
  public static Type commonSuperType(Type t1, Type t2) {
    if (t1.equals(t2)) {
      return t1;
    }
    if (t1 == ERROR || t2 == ERROR) {
      return ERROR;
    }

    boolean t1Primitive =
        (t1 == INTEGER || t1 == STRING || t1 == BOOLEAN || t1 == DOUBLE || t1 == FLOAT);
    boolean t2Primitive =
        (t2 == INTEGER || t2 == STRING || t2 == BOOLEAN || t2 == DOUBLE || t2 == FLOAT);

    if (TypeResolver.isNumeric(t1) && TypeResolver.isNumeric(t2)) {
      return TypeResolver.widenNumeric(t1, t2); // INTEGER ⊂ FLOAT ⊂ DOUBLE
    }
    if (t1Primitive && t2Primitive && !t1.equals(t2)) { // NOSONAR S2589: types may equal at runtime
      return ANY;
    }

    if (t1.isCollection() && t2.isCollection()) {
      Type elemSuper = commonSuperType(t1.getElementType(), t2.getElementType());

      boolean unique = t1.isUnique() && t2.isUnique();
      boolean ordered = t1.isOrdered() && t2.isOrdered();

      if (unique && ordered) {
        return orderedSet(elemSuper);
      }
      if (unique) {
        return set(elemSuper);
      }
      if (ordered) {
        return sequence(elemSuper);
      }
      return bag(elemSuper);
    }

    if (t1.isCollection() || t2.isCollection()) {
      return bag(ANY);
    }

    if (t1.isMirrorType() && t2.isMirrorType()) {
      return commonMirrorType(t1.getMirroredType(), t2.getMirroredType());
    }

    return ANY;
  }

  /**
   * Common supertype of {@code Mirror(s)} and {@code Mirror(t)}: the mirror of the more general of
   * {@code s} and {@code t} if they are related, otherwise {@code Mirror(ecore::EObject)} for two
   * metaclasses, otherwise {@link #ANY}.
   */
  private static Type commonMirrorType(Type s, Type t) {
    if (s.isConformantTo(t)) {
      return mirror(t);
    }
    if (t.isConformantTo(s)) {
      return mirror(s);
    }
    if (s.isMetaclassType() && t.isMetaclassType()) {
      return mirror(metaclassType(EcorePackage.Literals.EOBJECT));
    }
    return ANY;
  }

  // Neue innere Klasse nach MetaclassType:
  private static class EnumType extends Type {
    private final org.eclipse.emf.ecore.EEnum eEnum;

    private EnumType(org.eclipse.emf.ecore.EEnum eEnum) {
      this.eEnum = eEnum;
    }

    public org.eclipse.emf.ecore.EEnum getEEnum() {
      return eEnum;
    }

    @Override
    public boolean isConformantTo(Type other) {
      if (other == ERROR || other == ANY) {
        return true;
      }
      if (other instanceof EnumType otherEnum) {
        return this.eEnum.equals(otherEnum.eEnum);
      }
      return false;
    }

    @Override
    public String getTypeName() {
      return eEnum.getName();
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (!(obj instanceof EnumType other)) {
        return false;
      }
      return getTypeName().equals(other.getTypeName());
    }

    @Override
    public int hashCode() {
      return getTypeName().hashCode();
    }
  }

  // Factory-Methode:
  /**
   * Creates an enum type wrapping the given EEnum.
   *
   * @param eEnum the EMF enum
   * @return the wrapped enum type
   */
  public static Type enumType(org.eclipse.emf.ecore.EEnum eEnum) {
    return new EnumType(eEnum);
  }

  // Hilfsmethode:
  public boolean isEnumType() {
    return this instanceof EnumType;
  }

  /**
   * Returns the EEnum of an enumeration type.
   *
   * @param type the type
   * @return the EEnum, or null if {@code type} is no enumeration type
   */
  public static org.eclipse.emf.ecore.EEnum enumEEnum(Type type) {
    return type instanceof EnumType enumType ? enumType.getEEnum() : null;
  }

  /**
   * Checks structural equality of types.
   *
   * <p>Two types are equal if they have the same name, and for collection types, the same
   * multiplicity and element type.
   *
   * @param obj Object to compare against
   * @return true if types are structurally equal
   */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof Type other)) {
      return false;
    }

    if (!this.getTypeName().equals(other.getTypeName())) {
      return false;
    }

    if (this.isCollection() && other.isCollection()) {
      return this.getMultiplicity() == other.getMultiplicity()
          && this.getElementType().equals(other.getElementType());
    }

    return true;
  }

  /**
   * Computes hash code for type equality checks.
   *
   * <p>Hash combines type name, multiplicity, and element type for collections.
   *
   * @return Hash code for this type
   */
  @Override
  public int hashCode() {
    int result = getTypeName().hashCode();
    if (isCollection()) {
      result = 31 * result + getMultiplicity().hashCode();
      result = 31 * result + getElementType().hashCode();
    }
    return result;
  }

  /**
   * Builds a collection type from explicit unique/ordered flags: {@code (true, true)} → OrderedSet,
   * {@code (true, false)} → Set, {@code (false, true)} → Sequence, {@code (false, false)} → Bag.
   *
   * @param unique whether the resulting collection should be duplicate-free
   * @param ordered whether the resulting collection should be ordered
   * @param elementType the element type of the resulting collection
   * @return the collection type for the given Ctype combination
   */
  public static Type collectionKindFor(boolean unique, boolean ordered, Type elementType) {
    if (unique && ordered) {
      return orderedSet(elementType);
    } else if (unique) {
      return set(elementType);
    } else if (ordered) {
      return sequence(elementType);
    } else {
      return bag(elementType);
    }
  }

  /**
   * Returns a collection of the same kind (unique/ordered properties) as {@code collectionType}
   * with element type {@code newElementType}.
   *
   * @param collectionType the original collection type
   * @param newElementType the new element type
   * @return a collection of the same kind with the new element type
   */
  public static Type preserveCollectionKind(Type collectionType, Type newElementType) {
    return collectionKindFor(collectionType.isUnique(), collectionType.isOrdered(), newElementType);
  }

  /**
   * Checks conformance after the singleton/optional unwrapping rules for variable bindings.
   *
   * <p>The rules are:
   *
   * <ul>
   *   <li>{@code !cad::Box!} conforms to {@code cad::Box} (oclAsType result in let)
   *   <li>{@code cad::Box} conforms to {@code !cad::Box!} (bare type to singleton decl)
   *   <li>{@code ?Any?} conforms to {@code cad::Coordinate} (null comparison context)
   * </ul>
   *
   * @param initType the type of the initializer expression
   * @param declared the declared type of the variable
   * @return true if initType conforms to declared after unwrapping rules
   */
  public static boolean conformsWithUnwrapping(Type initType, Type declared) {
    if (initType.isSingleton() && initType.getElementType().isConformantTo(declared)) {
      return true;
    }
    if (declared.isSingleton() && initType.isConformantTo(declared.getElementType())) {
      return true;
    }
    return initType.isOptional() && initType.getElementType().isConformantTo(declared);
  }
}
