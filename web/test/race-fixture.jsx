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
  subscribeSpots(id, cb) {
    window.setStops = cb;
    return emit(spots)(id, cb);
  },
  async updateMyCrewStatus(values) {
    window.setMember({ ...member, ...values });
  },
  async toggleSkipSpot(_planId, spotId, skip) {
    window.setMember({ ...member, skippedSpotIds: skip ? [spotId] : [] });
  },
  subscribeSplits(_id, cb) {
    window.setSplits = cb;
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
    window.setMember = current => cb([
      current,
      { ...member, id: 'a', assignedSpotId: 'bridge', status: 'AT_SPOT', displayName: 'Alex' },
      { ...member, id: 'b', assignedSpotId: 'bridge', status: 'EN_ROUTE', displayName: 'Bailey' },
      { ...member, id: 'c', skippedSpotIds: ['bridge'], displayName: 'Cam' },
    ]);
    window.cardScenario = raceStatus => {
      window.deliverPlan({ ...plan, id: _id, raceStatus });
      window.setMember(member);
      window.setSplits([]);
      window.setStops([
        { ...spots[0], orderIndex: 0, name: 'Blue Bridge', distanceKm: 12, id: 'bridge' },
        { ...spots[1], orderIndex: 1, name: 'Station', distanceKm: 20, id: 'station' },
      ]);
    };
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
