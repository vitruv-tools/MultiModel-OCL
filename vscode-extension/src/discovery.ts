/**
 * Finding what the CLI needs in the workspace: the compiler jar and the model files of the project
 * a constraint file belongs to (see `projectFolders`).
 */
import * as vscode from 'vscode';
import * as fs from 'fs';
import * as path from 'path';
import { ProjectFiles, projectFilesFor } from './projectFolders';

/** The configured or bundled `multimodelocl.jar`, or `null`. */
export async function findCompilerJar(): Promise<string | null> {
    const config = vscode.workspace.getConfiguration('multimodelocl');
    const configured = config.get<string>('compilerPath');
    if (configured && fs.existsSync(configured)) return configured;

    const extPath = vscode.extensions.getExtension('multimodelocl.multimodelocl')?.extensionPath;
    if (extPath) {
        const bundled = path.join(extPath, 'lib', 'multimodelocl.jar');
        if (fs.existsSync(bundled)) return bundled;
    }

    return null;
}

/** The configured or bundled `language-server.jar`, or `null`. */
export function findLanguageServerJar(context: vscode.ExtensionContext): string | null {
    const config = vscode.workspace.getConfiguration('multimodelocl');
    const configured = config.get<string>('languageServerPath');
    if (configured && fs.existsSync(configured)) return configured;

    const bundled = path.join(context.extensionPath, 'lib', 'language-server.jar');
    if (fs.existsSync(bundled)) return bundled;

    return null;
}

/** The workspace folder of the constraint file, or the first one. */
export function workspaceRootOf(constraintFileUri?: vscode.Uri): string | undefined {
    return constraintFileUri
        ? vscode.workspace.getWorkspaceFolder(constraintFileUri)?.uri.fsPath
        : vscode.workspace.workspaceFolders?.[0]?.uri.fsPath;
}

/**
 * The model files of the project of the constraint file: its `ecore/`, `instances/` and
 * `pre-instances/` folders, found from the file's folder upwards within the workspace folder.
 */
export function findProjectFiles(document: vscode.TextDocument): ProjectFiles {
    return projectFilesFor(document.uri.fsPath, workspaceRootOf(document.uri));
}
