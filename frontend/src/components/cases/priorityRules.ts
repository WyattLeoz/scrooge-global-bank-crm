import { CATEGORY_LABEL, STATUS_LABEL, type PriorityRule } from '../../api/clientRequests';

const money = (amount: number) => `S$${amount.toLocaleString('en-SG', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

/** The rule's conditions in plain words, as the agent should read them: "Transaction dispute and mentions "stolen"". */
export function describeRule(rule: PriorityRule): string {
  const w = rule.when;
  const parts: string[] = [];
  if (w.categories?.length) parts.push(w.categories.map((c) => CATEGORY_LABEL[c]).join(' or '));
  if (w.statuses?.length) parts.push(`status ${w.statuses.map((s) => STATUS_LABEL[s]).join(' or ')}`);
  const words = (w.words ?? []).map((x) => x.trim()).filter(Boolean);
  if (words.length) parts.push(`the email mentions ${words.map((x) => `"${x}"`).join(' or ')}`);
  if (w.clientWaitingHours != null) parts.push(`the client has waited ${w.clientWaitingHours}+ hours for a reply`);
  if (w.openForDays != null) parts.push(`open ${w.openForDays}+ days`);
  if (w.noChangeForDays != null) parts.push(`no change for ${w.noChangeForDays}+ days`);
  if (w.amountAtLeast != null) parts.push(`the email mentions ${money(w.amountAtLeast)} or more`);
  if (w.categoryUnconfirmed != null) parts.push(w.categoryUnconfirmed ? 'the category is not confirmed' : 'the category is confirmed');
  if (w.flagged != null) parts.push(w.flagged ? 'you flagged it' : 'not flagged');
  if (w.dueWithinHours != null) parts.push(w.dueWithinHours === 0 ? 'overdue' : `due within ${w.dueWithinHours} hours, or overdue`);
  return parts.length ? parts.join(', and ') : 'No conditions yet: add at least one';
}

/** A copy with blank words and empty lists dropped, as the service stores it. */
export function tidyRule(rule: PriorityRule): PriorityRule {
  const w = rule.when;
  const words = (w.words ?? []).map((x) => x.trim()).filter(Boolean);
  return {
    name: rule.name.trim(),
    when: {
      categories: w.categories?.length ? w.categories : null,
      statuses: w.statuses?.length ? w.statuses : null,
      words: words.length ? words : null,
      clientWaitingHours: w.clientWaitingHours ?? null,
      openForDays: w.openForDays ?? null,
      noChangeForDays: w.noChangeForDays ?? null,
      amountAtLeast: w.amountAtLeast ?? null,
      categoryUnconfirmed: w.categoryUnconfirmed ?? null,
      flagged: w.flagged ?? null,
      dueWithinHours: w.dueWithinHours ?? null,
    },
  };
}

/** Moves the rule at `from` one place up (-1) or down (+1); out-of-range moves change nothing. */
export function moveRule<T>(rules: T[], from: number, by: -1 | 1): T[] {
  const to = from + by;
  if (to < 0 || to >= rules.length) return rules;
  const next = [...rules];
  [next[from], next[to]] = [next[to], next[from]];
  return next;
}
