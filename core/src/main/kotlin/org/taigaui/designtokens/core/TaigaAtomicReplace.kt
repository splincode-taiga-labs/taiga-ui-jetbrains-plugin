package org.taigaui.designtokens.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal fun replaceCatalogAtomically(
    source: Path,
    target: Path,
): Path = Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
