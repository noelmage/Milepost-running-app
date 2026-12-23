import { plan, spots, member } from './race-data';

const noop = () => {};
export function onAuthStateChanged(_auth, callback) {
  callback({ uid: member.id, displayName: member.displayName });
  return noop;
}

window.sent = [];
export class MilepostRepository {
  subscribeMyPlans(_uid, callback, fail) {
    if (!sessionStorage.getItem('retried')) {
      sessionStorage.setItem('retried', '1');
      fail(new Error('Test failure'));
    } else {
      callback([plan], !navigator.onLine);
    }
    return noop;
  }
  subscribePlan(_id, callback) {
    callback(plan, !navigator.onLine);
    return noop;
  }
  subscribeSpots(_id, callback) {
    callback(spots);
    return noop;
  }
  subscribeCrew(_id, callback) {
    callback([member]);
    return noop;
  }
  subscribeSplits(_id, callback) {
    this.echo = callback;
    callback([]);
    return noop;
  }
  async managePlanPreview(planId, action) {
    if (planId !== plan.id) throw Error('Unexpected plan');
    return action === 'publish' ? { token: 'ab'.repeat(24) } : {};
  }
  async syncSplit(split) {
    // A stale navigator.onLine value must never acknowledge an offline write.
    const response = await fetch('/test-splits', { method: 'POST', headers: { 'X-Split-Id': split.id } });
    if (!response.ok) throw new Error('Split unavailable');
    window.sent.push(split.id);
    this.echo([{ ...split, createdAtMillis: Date.now(), verifiedAuthorName: 'Morgan', recordedByUid: member.id }]);
    return {};
  }
}
