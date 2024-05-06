/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.DataLinkType;

/**
 * Information about the link used to exchange data with an accessory.
 */
parcelable DataLinkInfo {
    /**
     * The type of the link.
     */
    DataLinkType type;

    /**
     * The data link ID of the accessory, see DataLinkType for its format.
     */
    String id;
}
