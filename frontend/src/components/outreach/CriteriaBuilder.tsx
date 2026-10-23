import type { Condition } from '@/api/outreachTypes';
import { criteriaFields, newCondition } from '@/lib/outreachForm';
import { label } from '@/lib/outreachLabels';
import { Button } from '@/components/ui/Button';
import { SelectField, TextField, FieldShell } from '@/components/ui/Field';
const fieldLabels: Record<string, string> = {
  ageYears: 'Age (years)',
  tenureMonths: 'Relationship length (months)',
  activeAccountCount: 'Active accounts',
  monthsSinceLastContact: 'Months since last contact',
  depositBand: 'Deposit band',
  engagementState: 'Engagement state',
  accountTypes: 'Account types',
  convertedProducts: 'Converted products',
};
const operatorLabels: Record<string, string> = {
  gte: 'At least',
  lte: 'At most',
  between: 'Between',
  eq: 'Is',
  in: 'Is one of',
  notIn: 'Is not one of',
  includes: 'Includes',
  excludes: 'Excludes',
};
export function ConditionEditor({
  value,
  onChange,
  prefix,
  error,
  errorControl = 'value',
}: {
  value: Condition;
  onChange: (v: Condition) => void;
  prefix: string;
  error?: string;
  errorControl?: string;
}) {
  const spec = criteriaFields[value.field];
  return (
    <div className="grid gap-3 sm:grid-cols-3">
      <SelectField
        label={`${prefix} field`}
        value={value.field}
        options={Object.keys(criteriaFields).map((k) => ({ value: k, label: fieldLabels[k] }))}
        error={errorControl === 'field' ? error : undefined}
        onChange={(e) => {
          const s = criteriaFields[e.target.value];
          onChange({
            field: e.target.value,
            op: s.ops[0],
            value: e.target.value === 'engagementState' ? ['ACTIVE'] : (s.values?.[0] ?? 0),
          });
        }}
      />
      <SelectField
        label={`${prefix} operator`}
        value={value.op}
        options={(spec?.ops ?? []).map((v) => ({ value: v, label: operatorLabels[v] }))}
        error={errorControl === 'op' ? error : undefined}
        onChange={(e) =>
          onChange({
            ...value,
            op: e.target.value,
            value: e.target.value === 'between' ? [0, 100] : value.op === 'between' ? 0 : value.value,
          })
        }
      />
      {value.field === 'engagementState' ? (
        <FieldShell label={`${prefix} values`} error={errorControl === 'value' ? error : undefined}>
          {({ id, describedBy, invalid }) => (
            <select
              multiple
              id={id}
              aria-describedby={describedBy}
              aria-invalid={invalid || undefined}
              className="outreach-input h-28"
              value={Array.isArray(value.value) ? value.value.map(String) : []}
              onChange={(e) => onChange({ ...value, value: Array.from(e.target.selectedOptions, (o) => o.value) })}
            >
              {spec.values?.map((v) => (
                <option key={v} value={v}>
                  {label(v)}
                </option>
              ))}
            </select>
          )}
        </FieldShell>
      ) : spec?.values ? (
        <SelectField
          label={`${prefix} value`}
          error={errorControl === 'value' ? error : undefined}
          value={String(value.value)}
          options={spec.values.map((v) => ({ value: v, label: label(v) }))}
          onChange={(e) => onChange({ ...value, value: e.target.value })}
        />
      ) : value.op === 'between' ? (
        <div className="flex gap-2">
          {[0, 1].map((i) => (
            <TextField
              key={i}
              label={`${prefix} ${i === 0 ? 'minimum' : 'maximum'}`}
              type="number"
              min={0}
              step={1}
              error={errorControl === 'value' && i === 0 ? error : undefined}
              value={Array.isArray(value.value) ? value.value[i] : 0}
              onChange={(e) => {
                const range = Array.isArray(value.value) ? [...value.value] : [0, 100];
                range[i] = Number(e.target.value);
                onChange({ ...value, value: range });
              }}
            />
          ))}
        </div>
      ) : (
        <TextField
          label={`${prefix} value`}
          error={errorControl === 'value' ? error : undefined}
          type="number"
          min={0}
          step={1}
          value={String(value.value)}
          onChange={(e) => onChange({ ...value, value: Number(e.target.value) })}
        />
      )}
    </div>
  );
}
export function CriteriaBuilder({
  conditions,
  onChange,
  errorIndex,
  errorControl,
  error,
}: {
  conditions: Condition[];
  onChange: (rows: Condition[]) => void;
  errorIndex?: number;
  errorControl?: string;
  error?: string;
}) {
  return (
    <div className="space-y-4">
      <p className="text-sm text-ink-secondary">Clients must match all conditions.</p>
      {conditions.map((row, i) => (
        <div key={i} className={`space-y-3 rounded-lg border bg-subtle/50 p-4 ${errorIndex === i ? 'border-rose-300' : 'border-line'}`}>
          <ConditionEditor
            value={row}
            prefix={`Condition ${i + 1}`}
            error={errorIndex === i ? error : undefined}
            errorControl={errorControl}
            onChange={(next) => onChange(conditions.map((c, n) => (n === i ? next : c)))}
          />
          <Button size="sm" disabled={conditions.length === 1} onClick={() => onChange(conditions.filter((_, n) => n !== i))}>
            Remove condition {i + 1}
          </Button>
        </div>
      ))}
      <Button onClick={() => onChange([...conditions, newCondition()])}>Add condition</Button>
    </div>
  );
}
