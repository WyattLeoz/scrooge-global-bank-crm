import { Bar, BarChart, CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import type { LakeChart, LakeQuery } from '@/api/lake';

/** One colour per series, up to the three the agent may ask for. */
const SERIES = ['var(--color-accent)', 'var(--color-slate-400)', 'var(--color-brand)'];
const TICK = { fontSize: 11, fill: 'var(--color-ink-muted)' };
/** A timestamp at midnight is a day, week or month bucket: show the date alone. */
const MIDNIGHT = /^(\d{4}-\d{2}-\d{2})[ T]00:00:00/;

export interface ChartData {
  chart: LakeChart;
  points: Record<string, string | number | null>[];
}

/** The query's rows as chart points, or null when the query has no chart or its rows cannot be drawn. */
export function chartData(query: LakeQuery): ChartData | null {
  const chart = query.chart;
  if (!chart || query.error || query.rows.length < 2) return null;
  const at = (column: string) => query.columns.indexOf(column);
  if (at(chart.x) < 0 || chart.y.some((column) => at(column) < 0)) return null;
  const points = query.rows.map((row) => {
    const x = row[at(chart.x)];
    const point: Record<string, string | number | null> = { [chart.x]: label(x) };
    for (const column of chart.y) {
      const value = row[at(column)];
      // Decimals arrive as numeric strings.
      point[column] = value === null || value === undefined || value === '' ? null : Number(value);
    }
    return point;
  });
  if (points.some((point) => chart.y.some((column) => Number.isNaN(point[column])))) return null;
  return { chart, points };
}

function label(value: unknown): string {
  if (value === null || value === undefined) return '(none)';
  const text = String(value);
  return MIDNIGHT.exec(text)?.[1] ?? text;
}

/** The chart the agent chose for its answering query, drawn from that query's rows only. */
export function AnswerChart({ data }: { data: ChartData }) {
  const { chart, points } = data;
  const several = chart.y.length > 1;
  const Chart = chart.type === 'line' ? LineChart : BarChart;
  return (
    <figure className="mt-3 rounded-md border border-line bg-white p-3">
      <figcaption className="mb-2 text-[12px] font-semibold text-ink">{chart.title ?? chart.y.join(', ')}</figcaption>
      <div
        className="h-48"
        role="img"
        aria-label={`${chart.type === 'line' ? 'Line' : 'Bar'} chart of ${chart.y.join(', ')} by ${chart.x}`}
      >
        <ResponsiveContainer width="100%" height="100%">
          <Chart data={points} margin={{ top: 4, right: 8, bottom: 0, left: -16 }}>
            <CartesianGrid vertical={false} stroke="var(--color-line-subtle)" />
            <XAxis dataKey={chart.x} tick={TICK} tickLine={false} axisLine={false} minTickGap={12} />
            <YAxis tick={TICK} tickLine={false} axisLine={false} allowDecimals width={48} />
            <Tooltip isAnimationActive={false} cursor={{ fill: 'var(--color-slate-50)' }} />
            {several && <Legend wrapperStyle={{ fontSize: 11 }} iconSize={8} itemSorter={null} />}
            {chart.y.map((column, n) =>
              chart.type === 'line' ? (
                <Line
                  key={column}
                  dataKey={column}
                  stroke={SERIES[n]}
                  strokeWidth={2}
                  dot={points.length <= 20}
                  connectNulls={false}
                  isAnimationActive={false}
                />
              ) : (
                <Bar key={column} dataKey={column} fill={SERIES[n]} radius={[3, 3, 0, 0]} maxBarSize={32} isAnimationActive={false} />
              ),
            )}
          </Chart>
        </ResponsiveContainer>
      </div>
    </figure>
  );
}
