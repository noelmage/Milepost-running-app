import React from 'react';
import { createRoot } from 'react-dom/client';
import { RaceDayScreen } from '../src/components/RaceDayScreen';
import { plan, spots, member } from './race-data';

window.start = plan.waveStartEpochMillis;
window.fetches = 0;
window.fetch = async () => {
  window.fetches++;
  return Response.json({ elements: [] });
};
const noop = () => {};
const emit = data => (_id, cb) => {
  const timer = setTimeout(() => cb(data), 100);
  return () => clearTimeout(timer);
};
let denied = true;
const repo = {
  subscribePlan(id, cb, fail) {
    if (id === 'retry' && denied) {
      denied = false;
      fail(new Error('Test failure'));
      return noop;
    }
    window.deliverPlan = cb;
    return emit({ ...plan, id })(id, cb);
  },
  subscribeSpots: emit(spots),
  subscribeSplits(_id, cb) {
    window.finish = splits => {
      cb(splits);
      window.deliverPlan({ ...plan, id: _id, raceStatus: 'FINISHED' });
    };
    cb([]);
    return noop;
  },
  updateRaceStatus(id, raceStatus) {
    window.deliverPlan({ ...plan, id, raceStatus });
  },
  subscribeCrew(_id, cb) {
    cb([member]);
    window.refreshCrew = () => cb([
      { ...member }, { ...member, id: 'v', displayName: 'Alex', role: 'SUPPORTER' },
    ]);
    return noop;
  },
};

const root = createRoot(document.getElementById('root'));
window.openPlan = id => root.render(
  <RaceDayScreen
    key={id}
    user={{ uid: 'u' }}
    planId={id}
    repo={repo}
    isOnline
    pendingSplits={[]}
    storageFailed={false}
    onRetryStorage={noop}
    onQueueSplit={split => {
      window.lastSplit = split;
      return true;
    }}
    onRemovePendingSplit={noop}
    onReconcileSplits={noop}
    onSyncNow={noop}
    onBack={noop}
  />,
);
window.openPlan('p');
