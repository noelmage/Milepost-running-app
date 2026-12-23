import fs from 'node:fs';
import path from 'node:path';
import { expect, it } from 'vitest';
import { departure } from './departure';

const cases = fs.readFileSync(path.resolve(__dirname, '../../../shared/next-stop.csv'), 'utf8');
for (const row of cases.trim().split(/\r?\n/).slice(1)) {
  it('matches Android for departure ' + row, () => {
    const [eta, travel, buffer, running, action, spare, leave] = row.split(',');
    const now = 1800000000000;
    expect(departure(now + Number(eta) * 1000, travel ? Number(travel) : null,
      Number(buffer), running === 'true' ? now : null)).toEqual({
      action, spare: spare ? Number(spare) : null, leave: leave ? now + Number(leave) * 1000 : null,
    });
  });
}
