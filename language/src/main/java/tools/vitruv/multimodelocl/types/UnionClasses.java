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

package tools.vitruv.multimodelocl.types;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.util.EcoreUtil;

/**
 * The type of {@code self} in {@code context {A, B} inv: …} (#34): a synthetic {@link EClass} that
 * stands for "an instance of one of A, B".
 *
 * <p>It carries a copy of every structural feature that all member classes have by name, so that
 * {@code self.f} type checks through the ordinary property typing; at runtime a feature is read by
 * name on the actual instance. Whether the members' features named {@code f} have the same type is
 * checked by the type checker on access ({@link #memberFeatures}), as only it maps EMF types to OCL
 * types. The members are recorded in an annotation; a union class has no instances itself — its
 * instances are those of its members ({@link #members}).
 *
 * <p>Union classes are cached per member list, so that both type checking passes and the evaluator
 * see the same {@code EClass} object. The cache is an adapter on the first member, so a union lives
 * exactly as long as its metamodel: reloading a metamodel (as the language server does) leaves no
 * union behind.
 */
public final class UnionClasses {

  /** Source of the annotation that marks a union class and lists its members. */
  public static final String ANNOTATION = "http://vitruv.tools/multimodelocl/union";

  private UnionClasses() {}

  /** The union classes whose first member is the adapted class, by member list. */
  private static final class Cache extends AdapterImpl {
    private final Map<List<EClass>, EClass> unions = new HashMap<>();

    @Override
    public boolean isAdapterForType(Object type) {
      return type == Cache.class;
    }
  }

  /**
   * Returns the union class of {@code members} (at least two distinct classes).
   *
   * @param members the member classes, in declaration order
   * @return the cached union class
   */
  public static EClass of(List<EClass> members) {
    List<EClass> key = List.copyOf(members);
    EClass first = key.get(0);
    synchronized (UnionClasses.class) {
      Cache cache = (Cache) EcoreUtil.getExistingAdapter(first, Cache.class);
      if (cache == null) {
        cache = new Cache();
        first.eAdapters().add(cache);
      }
      return cache.unions.computeIfAbsent(key, UnionClasses::create);
    }
  }

  /**
   * Whether {@code eClass} is a union class.
   *
   * @param eClass the class, may be {@code null}
   * @return true if it was created by {@link #of}
   */
  public static boolean isUnion(EClass eClass) {
    return eClass != null && eClass.getEAnnotation(ANNOTATION) != null;
  }

  /**
   * The member classes of a union class, or {@code eClass} alone for any other class.
   *
   * @param eClass the class
   * @return the classes whose instances are instances of {@code eClass}
   */
  public static List<EClass> members(EClass eClass) {
    EAnnotation annotation = eClass.getEAnnotation(ANNOTATION);
    if (annotation == null) {
      return List.of(eClass);
    }
    List<EClass> members = new ArrayList<>();
    for (EObject reference : annotation.getReferences()) {
      members.add((EClass) reference);
    }
    return members;
  }

  /**
   * The features named {@code name} of the members of a union class, one per member in member
   * order; a member without such a feature contributes {@code null}.
   *
   * @param union the union class
   * @param name the feature name
   * @return the members' features
   */
  public static List<EStructuralFeature> memberFeatures(EClass union, String name) {
    List<EStructuralFeature> features = new ArrayList<>();
    for (EClass member : members(union)) {
      features.add(member.getEStructuralFeature(name));
    }
    return features;
  }

  /**
   * The name of a union class as written, e.g. {@code {edge::SubA, edge::SubB}}.
   *
   * @param union the union class
   * @return its name
   */
  public static String name(EClass union) {
    return union.getName();
  }

  private static EClass create(List<EClass> members) {
    EClass union = EcoreFactory.eINSTANCE.createEClass();
    union.setName(
        members.stream()
            .map(m -> m.getEPackage().getName() + "::" + m.getName())
            .collect(Collectors.joining(", ", "{", "}")));
    EAnnotation annotation = EcoreFactory.eINSTANCE.createEAnnotation();
    annotation.setSource(ANNOTATION);
    annotation.getReferences().addAll(members);
    union.getEAnnotations().add(annotation);
    for (EStructuralFeature feature : members.get(0).getEAllStructuralFeatures()) {
      boolean shared =
          members.stream().allMatch(m -> m.getEStructuralFeature(feature.getName()) != null);
      if (shared) {
        union.getEStructuralFeatures().add(EcoreUtil.copy(feature));
      }
    }
    // a package of its own (never registered), so that nothing static keeps the union alive
    EPackage pkg = EcoreFactory.eINSTANCE.createEPackage();
    pkg.setName("context");
    pkg.setNsPrefix("context");
    pkg.setNsURI(ANNOTATION + "/" + union.getName());
    pkg.getEClassifiers().add(union);
    return union;
  }
}
