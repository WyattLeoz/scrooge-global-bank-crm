import type { VisualWorkflowDefinition, WorkflowDefinition, WorkflowStep } from '../api/outreachWorkflows';

export function toVisual(d: WorkflowDefinition): VisualWorkflowDefinition {
  if (d.schemaVersion === 2) return d;
  return {
    schemaVersion: 2,
    trigger: 'CHECK_IN',
    noSuccessfulContactMonths: d.noSuccessfulContactMonths,
    steps: [
      { id: 'eligibility', type: 'ELIGIBILITY', name: 'Check eligibility' },
      { id: 'email-1', type: 'EMAIL', name: 'Check-in email', email: d.email },
      { id: 'wait-1', type: 'WAIT', name: 'Wait before follow-up', businessDays: d.waitBusinessDays },
      { id: 'call-1', type: 'CALL_TASK', name: 'Follow-up call' },
      { id: 'end', type: 'END', name: 'End' },
    ],
  };
}
export function shapeErrors(d: VisualWorkflowDefinition): string[] {
  const errors: string[] = [],
    s = d.steps;
  if (d.noSuccessfulContactMonths < 3 || d.noSuccessfulContactMonths > 12 || !Number.isInteger(d.noSuccessfulContactMonths))
    errors.push('Audience must use 3–12 whole calendar months.');
  if (s.length < 3 || s.length > 7 || s.length % 2 === 0)
    errors.push('Use an email, waits between actions, optional reminder and final call task, then End.');
  if (s[0]?.type !== 'ELIGIBILITY' || s[0]?.id !== 'eligibility' || s.at(-1)?.type !== 'END' || s.at(-1)?.id !== 'end')
    errors.push('Eligibility and End are locked.');
  if (s[1]?.type !== 'EMAIL') errors.push('The first action must be an email.');
  if (new Set(s.map((x) => x.id)).size !== s.length) errors.push('Step IDs must be unique.');
  if (s.filter((x) => x.type === 'EMAIL').length > 2 || s.filter((x) => x.type === 'CALL_TASK').length > 1)
    errors.push('At most two emails and one call task are supported.');
  s.forEach((x, i) => {
    if (i > 0 && i < s.length - 1 && (i % 2 ? !['EMAIL', 'CALL_TASK'].includes(x.type) : x.type !== 'WAIT'))
      errors.push('Actions must be separated by exactly one wait.');
    if (x.type === 'CALL_TASK' && i !== s.length - 2) errors.push('The call task must be the final action.');
    if (x.type === 'WAIT' && (!Number.isInteger(x.businessDays) || !x.businessDays || x.businessDays < 1 || x.businessDays > 30))
      errors.push('Each wait must use 1–30 whole business days.');
    if (!x.name.trim() || x.name.length > 80) errors.push('Each step needs a name up to 80 characters.');
    if (x.type === 'EMAIL') {
      const e = x.email;
      if (!e?.subject.trim() || !e.body.trim() || e.subject.length > 150 || e.body.length > 4000)
        errors.push('Email subject and body are required (150 / 4000 character limits).');
      if (e && /[{}]|<|>|https?:\/\/|www\./i.test((e.subject + e.body).replaceAll('{firstName}', '').replaceAll('{agentName}', '')))
        errors.push('Use plain text and only {firstName} / {agentName} merge fields.');
    }
  });
  if (s.reduce((n, x) => n + (x.businessDays ?? 0), 0) > 30)
    errors.push('Total wait cannot exceed 30 business days; runs expire after 45 calendar days.');
  return [...new Set(errors)];
}
function checked(d: VisualWorkflowDefinition): VisualWorkflowDefinition {
  const error = shapeErrors(d)[0];
  if (error) throw new Error(error);
  return d;
}
export function insertAction(
  d: VisualWorkflowDefinition,
  type: 'EMAIL' | 'CALL_TASK',
  index: number,
  suffix = crypto.randomUUID().slice(0, 8),
): VisualWorkflowDefinition {
  if (index < 2 || index >= d.steps.length)
    throw new Error('Insert after the first email and before End; the trigger and eligibility are locked.');
  if (type === 'EMAIL' && d.steps.filter((s) => s.type === 'EMAIL').length >= 2) throw new Error('Only one reminder email is supported.');
  if (type === 'CALL_TASK' && d.steps.some((s) => s.type === 'CALL_TASK')) throw new Error('Only one final call task is supported.');
  const action: WorkflowStep =
    type === 'EMAIL'
      ? {
          id: `email-${suffix}`,
          type,
          name: 'Reminder email',
          email: {
            subject: 'A short follow-up, {firstName}',
            body: 'Hello {firstName},\nA short note to say I am here if you need anything. Please contact {agentName}.',
          },
        }
      : { id: `call-${suffix}`, type, name: 'Follow-up call' };
  const steps = [...d.steps];
  steps.splice(
    index,
    0,
    { id: `wait-${suffix}`, type: 'WAIT', name: `Wait before ${type === 'EMAIL' ? 'reminder' : 'call'}`, businessDays: 5 },
    action,
  );
  return checked({ ...d, steps });
}
export function removeStep(d: VisualWorkflowDefinition, id: string): VisualWorkflowDefinition {
  const i = d.steps.findIndex((s) => s.id === id),
    step = d.steps[i];
  if (!step || !['EMAIL', 'CALL_TASK'].includes(step.type))
    throw new Error('Only optional email and call actions can be removed. Waits belong to the next action.');
  if (step.type === 'EMAIL' && d.steps.filter((s) => s.type === 'EMAIL').length === 1) throw new Error('At least one email is required.');
  const steps = [...d.steps];
  steps.splice(i === 1 ? i : i - 1, 2);
  return checked({ ...d, steps });
}
export function reorderStep(d: VisualWorkflowDefinition, id: string, targetId: string): VisualWorkflowDefinition {
  if (id === targetId) return d;
  const a = d.steps.findIndex((s) => s.id === id),
    b = d.steps.findIndex((s) => s.id === targetId);
  if (a < 0 || b < 0 || !['EMAIL', 'WAIT'].includes(d.steps[a].type) || d.steps[a].type !== d.steps[b].type)
    throw new Error('Reorder emails with emails or waits with waits. Eligibility, End and the final call position are protected.');
  const steps = [...d.steps];
  [steps[a], steps[b]] = [steps[b], steps[a]];
  return checked({ ...d, steps });
}
export function stepSummary(s: WorkflowStep): string {
  if (s.type === 'EMAIL') return s.email?.subject || 'Configure an email template';
  if (s.type === 'WAIT') return `${s.businessDays} business days after the preceding email`;
  if (s.type === 'CALL_TASK') return 'Create work for the Agent; no call is logged';
  if (s.type === 'ELIGIBILITY') return 'Ownership · consent · contact limits · fresh data';
  return 'No further automatic actions';
}
