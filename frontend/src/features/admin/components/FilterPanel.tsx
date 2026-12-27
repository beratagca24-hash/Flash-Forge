import { type SubmitEvent, useId, useState } from 'react';

import { Button } from '../../../shared/components/Button';
import { ChoiceField, SelectField, TextField } from '../../../shared/components/fields';
import { ChevronDownIcon, FilterIcon } from '../../../shared/components/icons';
import { fromLocalInput, toLocalInput } from '../../../shared/lib/dateTime';
import { isUuid } from '../../../shared/lib/uuid';
import type { Filter } from '../api/adminList';

type Values = Record<string, string>;

interface FilterPanelProps {
  filters: readonly Filter[];
  /** The filters of the address. */
  applied: Values;
  onApply: (filters: Values) => void;
}

/** The latest time a field accepts; without it, years with five digits can be typed. */
const LAST_TIME = '9999-12-31T23:59';

const PANEL = 'mb-8 rounded-panel bg-surface shadow-card';
/** As far down as the label of the field beside it, so that both controls are in line. */
const BESIDE_FIELD = 'mt-5.5';

/** The filters of a list. They take effect together, with the button or the Enter key. */
export function FilterPanel({ filters, applied, onApply }: FilterPanelProps) {
  const fieldsId = useId();
  const [isOpen, setIsOpen] = useState(false);
  const address = JSON.stringify(applied);
  const [draft, setDraft] = useState(() => ({ address, values: toFields(filters, applied) }));
  const [errors, setErrors] = useState<Values>({});
  if (draft.address !== address) {
    // The address changed without the fields: back, forward, "clear filters" or a link.
    setDraft({ address, values: toFields(filters, applied) });
    setErrors({});
  }

  function change(name: string, value: string) {
    setDraft({ address, values: { ...draft.values, [name]: value } });
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const { values, errors: found } = readFields(filters, draft.values, form);
    setErrors(found);
    const [firstError] = Object.keys(found);
    if (firstError === undefined) {
      onApply(values);
    } else {
      (form.elements.namedItem(firstError) as HTMLElement | null)?.focus();
    }
  }

  const field = (filter: Filter) => (
    <FilterField
      key={filter.name}
      filter={filter}
      value={draft.values[filter.name] ?? ''}
      error={errors[filter.name]}
      onChange={(value) => change(filter.name, value)}
    />
  );

  if (filters.length === 1) {
    // A single field, such as a search, needs no more room than the button that would hide it.
    return (
      <section aria-label="Filtreler" className={PANEL}>
        <form noValidate onSubmit={handleSubmit} className="flex items-start gap-3 p-4">
          <div className="min-w-0 flex-1 md:max-w-96">{filters.map(field)}</div>
          <Button type="submit" variant="secondary" className={BESIDE_FIELD}>
            Filtrele
          </Button>
        </form>
      </section>
    );
  }
  const times = filters.filter(({ kind }) => kind === 'time');
  const others = filters.filter(({ kind }) => kind !== 'time');
  const count = Object.keys(applied).length;
  return (
    <section aria-label="Filtreler" className={PANEL}>
      <button
        type="button"
        aria-expanded={isOpen}
        aria-controls={fieldsId}
        onClick={() => setIsOpen(!isOpen)}
        className="flex min-h-11 w-full cursor-pointer items-center gap-2 rounded-panel px-4 font-semibold xl:hidden"
      >
        <FilterIcon />
        Filtreler{count > 0 && ` (${count} etkin)`}
        <ChevronDownIcon className={`ml-auto size-5 ${isOpen ? 'rotate-180' : ''}`} />
      </button>
      <form
        id={fieldsId}
        noValidate
        onSubmit={handleSubmit}
        className={`grid grid-cols-1 items-start gap-x-5 gap-y-4 p-4 md:grid-cols-2 xl:grid-cols-3 ${isOpen ? '' : 'max-xl:hidden'}`}
      >
        {others.map(field)}
        {/* The range stays together: two columns of the same grid, side by side from sm on. */}
        <div className="col-span-full grid grid-cols-1 items-start gap-x-5 gap-y-4 sm:grid-cols-2 xl:col-span-2">
          {times.map(field)}
        </div>
        {/* With three columns, the button is beside the last field unless the line is full. */}
        <Button
          type="submit"
          variant="secondary"
          className={`md:col-start-1 md:justify-self-start ${filters.length % 3 === 0 ? '' : 'xl:col-start-3 xl:mt-5.5'}`}
        >
          Filtrele
        </Button>
      </form>
    </section>
  );
}

interface FilterFieldProps {
  filter: Filter;
  value: string;
  error: string | undefined;
  onChange: (value: string) => void;
}

function FilterField({ filter, value, error, onChange }: FilterFieldProps) {
  const { name, label } = filter;
  const common = { name, label, value, error };
  switch (filter.kind) {
    case 'choice':
      return (
        <SelectField
          {...common}
          onChange={({ target }) => onChange(target.value)}
        >
          <option value="">Tümü</option>
          {filter.choices.map((choice) => (
            <option key={choice.value} value={choice.value}>
              {choice.label}
            </option>
          ))}
        </SelectField>
      );
    case 'flag':
      return (
        <ChoiceField
          type="checkbox"
          name={name}
          checked={value === 'true'}
          onChange={({ target }) => onChange(target.checked ? 'true' : '')}
          className="xl:mt-5.5"
        >
          {label}
        </ChoiceField>
      );
    case 'time':
      return (
        <TextField
          {...common}
          type="datetime-local"
          max={LAST_TIME}
          onChange={({ target }) => onChange(target.value)}
        />
      );
    case 'id':
    case 'text':
      return (
        <TextField
          {...common}
          autoComplete="off"
          spellCheck={false}
          maxLength={filter.kind === 'text' ? filter.maxLength : undefined}
          // Two columns beside the menu are too narrow for a whole ID.
          className={filter.kind === 'id' ? 'md:max-lg:col-span-full' : undefined}
          onChange={({ target }) => onChange(target.value)}
        />
      );
  }
}

function toFields(filters: readonly Filter[], applied: Values): Values {
  return Object.fromEntries(
    filters.map(({ name, kind }) => {
      const value = applied[name] ?? '';
      return [name, kind === 'time' && value !== '' ? toLocalInput(value) : value];
    }),
  );
}

/** The filters that are set, as the API wants them, and what is wrong with the others. */
function readFields(filters: readonly Filter[], fields: Values, form: HTMLFormElement) {
  const values: Values = {};
  const errors: Values = {};
  for (const { name, kind } of filters) {
    const text = (fields[name] ?? '').trim();
    if (kind === 'time') {
      const input = form.elements.namedItem(name) as HTMLInputElement;
      const instant = fromLocalInput(text);
      if (instant !== undefined) {
        values[name] = instant;
      } else if (text !== '' || input.validity.badInput) {
        // A half filled field has no value, but it is not empty for the user.
        errors[name] = 'Tarihi ve saati eksiksiz girin.';
      }
    } else if (kind === 'id' && text !== '' && !isUuid(text)) {
      errors[name] = 'Kimliğin tamamını girin (36 karakter).';
    } else if (text !== '') {
      values[name] = text;
    }
  }
  const { createdFrom, createdTo } = values;
  if (createdFrom !== undefined && createdTo !== undefined && createdFrom >= createdTo) {
    errors.createdTo = 'Bitiş, başlangıçtan sonra olmalı.';
  }
  return { values, errors };
}
