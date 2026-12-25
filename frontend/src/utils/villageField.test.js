import test from 'node:test';
import assert from 'node:assert/strict';
import {
    VILLAGE_TEXT_PLACEHOLDER,
    getVillageFieldMode,
    preserveVillageValue
} from './villageField.js';

test('uses exact required placeholder text', () => {
    assert.equal(VILLAGE_TEXT_PLACEHOLDER, 'Enter village / town / city name');
});

test('returns disabled when no taluka is selected', () => {
    assert.equal(
        getVillageFieldMode({
            taluka: '',
            isLoading: false,
            hasLoaded: false,
            hasError: false,
            villages: []
        }),
        'disabled'
    );
});

test('returns loading while villages request is in flight', () => {
    assert.equal(
        getVillageFieldMode({
            taluka: 'Haveli',
            isLoading: true,
            hasLoaded: false,
            hasError: false,
            villages: []
        }),
        'loading'
    );
});

test('returns error separately from empty list when API call fails', () => {
    assert.equal(
        getVillageFieldMode({
            taluka: 'Haveli',
            isLoading: false,
            hasLoaded: false,
            hasError: true,
            villages: []
        }),
        'error'
    );
});

test('returns select dropdown when villages are available', () => {
    assert.equal(
        getVillageFieldMode({
            taluka: 'Haveli',
            isLoading: false,
            hasLoaded: true,
            hasError: false,
            villages: [{ id: 1, name: 'Pune' }]
        }),
        'select'
    );
});

test('returns text input when loading completed with zero villages', () => {
    assert.equal(
        getVillageFieldMode({
            taluka: 'Car Nicobar',
            isLoading: false,
            hasLoaded: true,
            hasError: false,
            villages: []
        }),
        'text'
    );
});

test('preserves village value when switching into empty list (text mode)', () => {
    assert.equal(preserveVillageValue('MyTown', []), 'MyTown');
});

test('preserves village value when switching into dropdown containing that value', () => {
    assert.equal(
        preserveVillageValue('Pune', [{ id: 1, name: 'Pune' }, { id: 2, name: 'Lohegaon' }]),
        'Pune'
    );
});

test('clears village value when switching into dropdown without that value', () => {
    assert.equal(
        preserveVillageValue('UnknownPlace', [{ id: 1, name: 'Pune' }]),
        ''
    );
});
