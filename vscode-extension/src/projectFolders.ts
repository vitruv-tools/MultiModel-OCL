/**
 * Finding the model folders of a MultiModelOCL project: `ecore/` (metamodels), `instances/` (the
 * models, the post-state) and `pre-instances/` (the pre-state for `pre`/`post` constraints), in
 * the folder of the constraint file or the nearest folder above it that has them, as in the
 * convention `model/src/main/{constraints.ocl, ecore/, instances/, pre-instances/}`. Uses only
 * `fs` and `path`, not `vscode`, so that it can be tested with `node --test`.
 */
import * as fs from 'fs';
import * as path from 'path';

/** The metamodel folder. */
export const ECORE_FOLDER = 'ecore';
/** The model folder: the post-state. */
export const INSTANCES_FOLDER = 'instances';
/** The model folder of the pre-state. */
export const PRE_INSTANCES_FOLDER = 'pre-instances';

/**
 * The nearest folder named `folderName` in `startDir` or above it, not above `stopDir` (the
 * workspace folder); `undefined` if there is none.
 */
export function findFolderUpwards(startDir: string, folderName: string, stopDir?: string): string | undefined {
    const stop = stopDir ? path.resolve(stopDir) : undefined;
    let dir = path.resolve(startDir);
    for (;;) {
        const candidate = path.join(dir, folderName);
        if (fs.existsSync(candidate) && fs.statSync(candidate).isDirectory()) {
            return candidate;
        }
        const parent = path.dirname(dir);
        if (dir === stop || parent === dir) {
            return undefined;
        }
        dir = parent;
    }
}

/**
 * The files directly in `folder`, sorted, without hidden ones; only those ending in `extension`
 * if given.
 */
export function filesIn(folder: string, extension?: string): string[] {
    return fs.readdirSync(folder)
        .filter(name => !name.startsWith('.'))
        .filter(name => extension === undefined || name.endsWith(extension))
        .map(name => path.join(folder, name))
        .filter(file => fs.statSync(file).isFile())
        .sort();
}

/** The model files of a project for one constraint file. */
export interface ProjectFiles {
    /** The `.ecore` files of the nearest `ecore/` folder. */
    ecoreFiles: string[];
    /** The files of the nearest `instances/` folder. */
    instanceFiles: string[];
    /**
     * The files of the `pre-instances/` folder next to that `instances/` folder; empty if there is
     * none, then `pre`/`post` constraints are skipped.
     */
    preInstanceFiles: string[];
}

/**
 * The model files for the constraint file `constraintFile`.
 *
 * @param stopDir the workspace folder, above which no folder is searched
 */
export function projectFilesFor(constraintFile: string, stopDir?: string): ProjectFiles {
    const start = path.dirname(constraintFile);
    const ecore = findFolderUpwards(start, ECORE_FOLDER, stopDir);
    const instances = findFolderUpwards(start, INSTANCES_FOLDER, stopDir);
    // the pre-state belongs to the post-state it sits next to
    const preInstances = instances && path.join(path.dirname(instances), PRE_INSTANCES_FOLDER);
    const hasPreInstances = preInstances !== undefined
        && fs.existsSync(preInstances) && fs.statSync(preInstances).isDirectory();
    return {
        ecoreFiles: ecore ? filesIn(ecore, '.ecore') : [],
        instanceFiles: instances ? filesIn(instances) : [],
        preInstanceFiles: hasPreInstances ? filesIn(preInstances) : [],
    };
}
