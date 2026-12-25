export const VILLAGE_TEXT_PLACEHOLDER = 'Enter village / town / city name';

/**
 * Determines which UI state the Village field should render.
 *
 * Keeps loading and API errors strictly distinct from an empty village list.
 *
 * @returns {'disabled' | 'loading' | 'error' | 'select' | 'text'}
 */
export function getVillageFieldMode({
    taluka,
    isLoading,
    hasLoaded,
    hasError,
    villages
}) {
    if (!taluka) {
        return 'disabled';
    }

    if (isLoading) {
        return 'loading';
    }

    if (hasError) {
        return 'error';
    }

    if (Array.isArray(villages) && villages.length > 0) {
        return 'select';
    }

    if (hasLoaded) {
        return 'text';
    }

    return 'disabled';
}

/**
 * Preserves the entered village value when switching between dropdown and text
 * input where practical.
 *
 * - In text mode (empty village list): preserves the current string.
 * - In select mode (non-empty list): preserves the value if it matches an
 *   option; otherwise clears it so the dropdown never holds an invalid value.
 */
export function preserveVillageValue(currentValue, nextVillages) {
    if (!currentValue) {
        return '';
    }

    if (!Array.isArray(nextVillages) || nextVillages.length === 0) {
        return currentValue;
    }

    const exists = nextVillages.some((v) => v && v.name === currentValue);
    return exists ? currentValue : '';
}
