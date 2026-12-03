import { test } from 'node:test';
import * as assert from 'node:assert/strict';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { filesIn, findFolderUpwards, projectFilesFor } from '../src/projectFolders';

/** A new temporary folder with the given files (paths relative to it; a trailing `/` makes a folder). */
function tree(entries: string[]): string {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'multimodelocl-project-'));
    for (const entry of entries) {
        const target = path.join(root, entry);
        if (entry.endsWith('/')) {
            fs.mkdirSync(target, { recursive: true });
        } else {
            fs.mkdirSync(path.dirname(target), { recursive: true });
            fs.writeFileSync(target, '');
        }
    }
    return root;
}

function withTree(entries: string[], body: (root: string) => void): void {
    const root = tree(entries);
    try {
        body(root);
    } finally {
        fs.rmSync(root, { recursive: true, force: true });
    }
}

test('findFolderUpwards finds the folder next to the start folder', () => {
    withTree(['src/ecore/'], root => {
        assert.equal(findFolderUpwards(path.join(root, 'src'), 'ecore'), path.join(root, 'src', 'ecore'));
    });
});

test('findFolderUpwards finds the nearest folder above', () => {
    withTree(['ecore/', 'a/ecore/', 'a/b/c/'], root => {
        assert.equal(findFolderUpwards(path.join(root, 'a', 'b', 'c'), 'ecore'), path.join(root, 'a', 'ecore'));
    });
});

test('findFolderUpwards does not search above the stop folder', () => {
    withTree(['ecore/', 'ws/a/'], root => {
        const ws = path.join(root, 'ws');
        assert.equal(findFolderUpwards(path.join(ws, 'a'), 'ecore', ws), undefined);
    });
});

test('findFolderUpwards ignores a file of that name', () => {
    withTree(['ecore'], root => {
        assert.equal(findFolderUpwards(root, 'ecore', root), undefined);
    });
});

test('filesIn lists the files sorted, without hidden files and subfolders', () => {
    withTree(['f/b.ecore', 'f/a.ecore', 'f/.hidden.ecore', 'f/c.xmi', 'f/sub/'], root => {
        const folder = path.join(root, 'f');
        assert.deepEqual(filesIn(folder), ['a.ecore', 'b.ecore', 'c.xmi'].map(n => path.join(folder, n)));
        assert.deepEqual(filesIn(folder, '.ecore'), ['a.ecore', 'b.ecore'].map(n => path.join(folder, n)));
    });
});

test('projectFilesFor finds metamodels, models and the pre-state', () => {
    withTree([
        'main/constraints.ocl', 'main/ecore/m.ecore', 'main/ecore/readme.txt',
        'main/instances/x.xmi', 'main/pre-instances/x.xmi',
    ], root => {
        const main = path.join(root, 'main');
        assert.deepEqual(projectFilesFor(path.join(main, 'constraints.ocl'), root), {
            ecoreFiles: [path.join(main, 'ecore', 'm.ecore')],
            instanceFiles: [path.join(main, 'instances', 'x.xmi')],
            preInstanceFiles: [path.join(main, 'pre-instances', 'x.xmi')],
        });
    });
});

test('projectFilesFor has no pre-state without a pre-instances folder', () => {
    withTree(['p/c.ocl', 'p/ecore/m.ecore', 'p/instances/x.xmi'], root => {
        assert.deepEqual(projectFilesFor(path.join(root, 'p', 'c.ocl'), root).preInstanceFiles, []);
    });
});

test('projectFilesFor takes the pre-state only next to the found instances folder', () => {
    withTree(['pre-instances/old.xmi', 'p/c.ocl', 'p/ecore/m.ecore', 'p/instances/x.xmi'], root => {
        assert.deepEqual(projectFilesFor(path.join(root, 'p', 'c.ocl'), root).preInstanceFiles, []);
    });
});

test('projectFilesFor is empty for a project without folders', () => {
    withTree(['c.ocl'], root => {
        assert.deepEqual(projectFilesFor(path.join(root, 'c.ocl'), root), {
            ecoreFiles: [], instanceFiles: [], preInstanceFiles: [],
        });
    });
});
