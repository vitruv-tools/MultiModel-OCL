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

package tools.vitruv.multimodelocl.typechecker;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcorePackage;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.RegisteredMetamodels;
import tools.vitruv.multimodelocl.types.UnionClasses;

/**
 * Classifies a cast between two classes ({@code oclAsType}) the way the evaluator decides it: an
 * element conforms to a class if that class is {@code ecore::EObject}, its class or a superclass.
 */
final class MetaclassCasts {

  /** How a cast from one class to another behaves for an element of the source class. */
  enum Kind {
    /** Every element of the source class is an instance of the target (upcast, same class). */
    ALWAYS,
    /** Only some elements are, the others are dropped (downcast, common subclass). */
    MAY_FAIL,
    /** No element can be: no class conforms to both. */
    IMPOSSIBLE
  }

  private MetaclassCasts() {}

  /**
   * Classifies the cast of an element of {@code from} to {@code to}.
   *
   * @param from the static class of the element (may be a union of a context list)
   * @param to the target class
   * @param metamodels the registered metamodels, searched for a common subclass; may be null
   * @return how the cast behaves
   */
  static Kind classify(EClass from, EClass to, ModelAccess metamodels) {
    if (UnionClasses.isUnion(from)) {
      return classifyUnion(UnionClasses.members(from), to, metamodels);
    }
    if (conforms(from, to)) {
      return Kind.ALWAYS;
    }
    if (UnionClasses.isUnion(to) || conforms(to, from)) {
      return Kind.MAY_FAIL;
    }
    for (EClass candidate : candidates(from, to, metamodels)) {
      if (conforms(candidate, from) && conforms(candidate, to)) {
        return Kind.MAY_FAIL; // EMF has multiple inheritance
      }
    }
    return metamodels == null ? Kind.MAY_FAIL : Kind.IMPOSSIBLE;
  }

  /** A union casts like its members: always if all always, impossible if all impossible. */
  private static Kind classifyUnion(List<EClass> members, EClass to, ModelAccess metamodels) {
    boolean always = true;
    boolean impossible = true;
    for (EClass member : members) {
      Kind kind = classify(member, to, metamodels);
      always &= kind == Kind.ALWAYS;
      impossible &= kind == Kind.IMPOSSIBLE;
    }
    if (always) {
      return Kind.ALWAYS;
    }
    return impossible ? Kind.IMPOSSIBLE : Kind.MAY_FAIL;
  }

  /** Whether an instance of {@code actual} is an instance of {@code target}, as at runtime. */
  private static boolean conforms(EClass actual, EClass target) {
    return target == EcorePackage.Literals.EOBJECT || target.isSuperTypeOf(actual);
  }

  /**
   * The classes of the registered metamodels and of the packages of {@code from} and {@code to}.
   */
  private static Set<EClass> candidates(EClass from, EClass to, ModelAccess metamodels) {
    Set<EClass> classes = new LinkedHashSet<>();
    if (metamodels != null) {
      classes.addAll(RegisteredMetamodels.classes(metamodels));
    }
    addClasses(rootPackage(from), classes);
    addClasses(rootPackage(to), classes);
    return classes;
  }

  private static EPackage rootPackage(EClass eClass) {
    EPackage pkg = eClass.getEPackage();
    while (pkg != null && pkg.getESuperPackage() != null) {
      pkg = pkg.getESuperPackage();
    }
    return pkg;
  }

  private static void addClasses(EPackage pkg, Set<EClass> classes) {
    if (pkg == null) {
      return;
    }
    for (EClassifier classifier : pkg.getEClassifiers()) {
      if (classifier instanceof EClass eClass) {
        classes.add(eClass);
      }
    }
    for (EPackage sub : pkg.getESubpackages()) {
      addClasses(sub, classes);
    }
  }
}
