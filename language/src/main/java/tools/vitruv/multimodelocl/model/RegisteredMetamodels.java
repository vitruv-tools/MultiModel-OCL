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

package tools.vitruv.multimodelocl.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcorePackage;

/**
 * The elements of the metamodels registered with a model access (#34): the range of {@code
 * ecore::EClass.allInstances()} (also of the other Ecore classes, e.g. {@code ecore::EPackage},
 * {@code ecore::EReference}) and of {@code c.oclSubtypes()}/{@code c.oclAllSubtypes()}.
 *
 * <p>These are all packages of {@link ModelAccess#metamodelPackages()} — for files the loaded
 * metamodels — with their subpackages and contents, each element once, in a fixed order (packages
 * in registry order, contents in pre-order). Metamodels do not change while constraints are
 * evaluated, so these are one-time metamodel checks.
 */
public final class RegisteredMetamodels {

  private RegisteredMetamodels() {}

  /**
   * Whether {@code eClass} is a class of the Ecore metamodel whose instances are metamodel elements
   * (e.g. {@code ecore::EClass}, {@code ecore::EPackage}); {@code ecore::EObject} is not, as every
   * model element is one.
   *
   * @param eClass the class
   * @return true if {@code eClass.allInstances()} ranges over the registered metamodels
   */
  public static boolean isEcoreClass(EClass eClass) {
    return eClass != null
        && eClass.getEPackage() == EcorePackage.eINSTANCE
        && eClass != EcorePackage.Literals.EOBJECT;
  }

  /**
   * Every element of the registered metamodels: the packages and all their contents.
   *
   * @param access the model access
   * @return the elements, each once
   */
  public static List<EObject> elements(ModelAccess access) {
    Set<EObject> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    List<EObject> elements = new ArrayList<>();
    for (EPackage ePackage : access.metamodelPackages()) {
      if (ePackage == null || !seen.add(ePackage)) {
        continue;
      }
      elements.add(ePackage);
      for (Iterator<EObject> it = ePackage.eAllContents(); it.hasNext(); ) {
        EObject element = it.next();
        if (seen.add(element)) {
          elements.add(element);
        }
      }
    }
    return elements;
  }

  /**
   * Every class of the registered metamodels.
   *
   * @param access the model access
   * @return the classes, each once
   */
  public static List<EClass> classes(ModelAccess access) {
    List<EClass> classes = new ArrayList<>();
    for (EObject element : elements(access)) {
      if (element instanceof EClass eClass) {
        classes.add(eClass);
      }
    }
    return classes;
  }
}
