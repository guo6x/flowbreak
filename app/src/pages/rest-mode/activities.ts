// Static rest-activity configuration. Pure data — no React, no browser side-effects.
import type { RestActivity, RestActivityId } from './types';

export const activities: RestActivity[] = [
  {
    id: 'eye',
    iconKey: 'eye',
    title: '眼部放松',
    desc: '把视线从屏幕移开',
    steps: [
      '放下手机，望向远处',
      '找一处喜欢的颜色',
      '让目光在远处停一停',
      '自然地眨几次眼',
      '轻轻放松眉心',
      '不用看屏幕，慢慢休息',
    ],
    color: '#8AC5A8',
  },
  {
    id: 'stretch',
    iconKey: 'stretch',
    title: '身体拉伸',
    desc: '放松下巴，动作轻一点',
    steps: [
      '轻轻提肩',
      '呼气时，放下肩膀',
      '轻轻提起双肩',
      '慢慢放松肩膀',
      '按舒服的幅度提肩',
      '让肩膀自然落下',
    ],
    color: '#91C5D5',
  },
  {
    id: 'breathe',
    iconKey: 'breathe',
    title: '深呼吸',
    desc: '按自己的节奏，不必刻意跟上',
    steps: [
      '缓缓吸气',
      '慢慢呼气',
      '让气息自然进入',
      '呼气，放松下巴',
      '轻轻吸气',
      '慢慢呼气，放松双肩',
    ],
    color: '#DBC394',
  },
];

// Match the native controls without changing existing /rest route indices.
export const guideChoices = ([
  { id: 'eye', label: '看远处' },
  { id: 'breathe', label: '深呼吸' },
  { id: 'stretch', label: '松肩颈' },
] as const).map(choice => ({
  ...choice,
  index: activities.findIndex(activity => activity.id === choice.id),
}));

export function getActivityByIndex(idx: number): RestActivity {
  const safe = ((idx % activities.length) + activities.length) % activities.length;
  return activities[safe];
}

export function findActivityById(id: RestActivityId): RestActivity | undefined {
  return activities.find(a => a.id === id);
}
