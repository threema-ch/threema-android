package ch.threema.app.libthreema.extensions

import ch.threema.app.BuildFlavor
import ch.threema.libthreema.FlavorType as LibthreemaFlavorType

fun BuildFlavor.getLibthreemaFlavorType(): LibthreemaFlavorType = when {
    IS_ON_PREM -> LibthreemaFlavorType.ON_PREM
    IS_WORK -> LibthreemaFlavorType.WORK
    else -> LibthreemaFlavorType.CONSUMER
}
