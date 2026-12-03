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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import tools.vitruv.multimodelocl.model.AnalyzedPackages;
import tools.vitruv.multimodelocl.model.EcoreLookup;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;

/**
 * A mutable in-memory model for evaluator tests: programmatically built EMF resources exposed as a
 * {@link ModelAccess}. Metamodels are taken from the global {@link EPackage.Registry} and from the
 * packages of the model content. {@link #edit} applies an edit and returns the state before it as a
 * {@link PreState}, for {@code pre}/{@code post}, {@code @pre} and {@code oclIsNew()} tests.
 *
 * <p>{@code getAllInstances} walks all content on every call; good enough for small test models.
 */
public final class LiveModel implements ModelAccess {

  private final List<Resource> modelResources;
  private final Map<String, EPackage> registry = new HashMap<>();
  private final Set<EPackage> packages = new LinkedHashSet<>();

  private LiveModel(List<Resource> modelResources) {
    this.modelResources = modelResources;
    for (Object value : AnalyzedPackages.snapshot(EPackage.Registry.INSTANCE)) {
      if (value instanceof EPackage pkg) {
        register(pkg);
      }
    }
    for (Resource resource : modelResources) {
      for (EObject root : resource.getContents()) {
        register(EcoreLookup.rootPackage(root.eClass()));
      }
    }
  }

  private void register(EPackage pkg) {
    registry.put(pkg.getName(), pkg);
    packages.add(pkg);
  }

  /** Wraps programmatically built resources as a live model. */
  public static LiveModel of(ResourceSet resourceSet, List<Resource> modelResources) {
    return new LiveModel(new ArrayList<>(modelResources));
  }

  /** Kept for the shape of tests written against a separate wrapper: the model itself. */
  public ModelAccess wrapper() {
    return this;
  }

  /** The model resources. */
  public List<Resource> modelResources() {
    return Collections.unmodifiableList(modelResources);
  }

  /** Every object of the model resources. */
  public List<EObject> allObjects() {
    List<EObject> all = new ArrayList<>();
    for (Resource resource : modelResources) {
      TreeIterator<EObject> it = resource.getAllContents();
      while (it.hasNext()) {
        all.add(it.next());
      }
    }
    return all;
  }

  /**
   * Snapshots the model, applies {@code edit} to it and returns the snapshot as the pre-state of
   * this (now post-state) model. Objects are matched by identity with their copies.
   */
  public PreState edit(Runnable edit) {
    EcoreUtil.Copier copier = new EcoreUtil.Copier();
    ResourceSet preSet = new ResourceSetImpl();
    preSet
        .getResourceFactoryRegistry()
        .getExtensionToFactoryMap()
        .put("*", new XMIResourceFactoryImpl());
    List<Resource> preResources = new ArrayList<>();
    for (Resource resource : modelResources) {
      Resource copy = preSet.createResource(resource.getURI());
      copy.getContents().addAll(copier.copyAll(resource.getContents()));
      preResources.add(copy);
    }
    copier.copyReferences();
    Map<EObject, EObject> postToPre = new IdentityHashMap<>(copier);
    edit.run();
    return new CopiedPreState(new LiveModel(preResources), postToPre, this);
  }

  /** Whether {@code object} is (still) contained in one of the model resources. */
  boolean contains(EObject object) {
    Resource resource = object.eResource();
    return resource != null && modelResources.contains(resource);
  }

  @Override
  public EClass resolveEClass(String metamodelName, String className) {
    return EcoreLookup.resolveEClassInRegistry(registry, metamodelName, className);
  }

  @Override
  public List<EObject> getAllInstances(EClass eClass) {
    List<EObject> instances = new ArrayList<>();
    for (EObject object : allObjects()) {
      if (eClass.isSuperTypeOf(object.eClass())) {
        instances.add(object);
      }
    }
    return instances;
  }

  @Override
  public Map<EClass, List<EObject>> getAllInstances(Collection<EClass> types) {
    Map<EClass, List<EObject>> result = new LinkedHashMap<>();
    for (EClass type : types) {
      result.put(type, getAllInstances(type));
    }
    return result;
  }

  @Override
  public EEnum resolveEEnum(String enumName) {
    return EcoreLookup.resolveEEnumInRegistry(registry, enumName);
  }

  @Override
  public EEnum resolveEEnum(String metamodelName, String enumName) {
    return EcoreLookup.resolveEEnumInRegistry(registry, metamodelName, enumName);
  }

  @Override
  public Set<String> getAvailableMetamodels() {
    return Collections.unmodifiableSet(registry.keySet());
  }

  @Override
  public Collection<EPackage> metamodelPackages() {
    return List.copyOf(packages);
  }

  @Override
  public String getInstanceNameByIndex(int index) {
    EObject root = getContextObjectByIndex(index);
    return root == null ? null : root.eClass().getName();
  }

  @Override
  public List<EObject> getAllRootObjects() {
    List<EObject> roots = new ArrayList<>();
    for (Resource resource : modelResources) {
      roots.addAll(resource.getContents());
    }
    return roots;
  }

  @Override
  public EObject getContextObjectByIndex(int index) {
    List<EObject> roots = getAllRootObjects();
    return index >= 0 && index < roots.size() ? roots.get(index) : null;
  }

  @Override
  public EClass resolveEClassByShortName(String shortName) {
    return EcoreLookup.resolveEClassByShortNameInRegistry(registry, shortName);
  }

  @Override
  public String getSourceFileForInstance(EObject instance) {
    Resource resource = instance.eResource();
    return resource == null || resource.getURI() == null ? null : resource.getURI().lastSegment();
  }
}
