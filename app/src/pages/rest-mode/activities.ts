// Static rest-activity configuration. Pure data — no React, no browser side-effects.
import type { RestActivity, RestActivityId } from './types';

export const activities: RestActivity[] = [
  {
    id: 'eye',
    iconKey: 'eye',
    title: '眼部放松',
    desc: '把视线从屏幕移开',
    steps: [
      '轻轻闭上眼睛',
      '放松眉心，慢慢睁眼',
      '看一看远处的景物',
      '自然地眨几次眼',
      '再把视线移向远处',
      '放松眼睛，轻轻呼吸',
    ],
    color: '#8AC5A8',
  },
  {
    id: 'stretch',
    iconKey: 'stretch',
    title: '身体拉伸',
    desc: '轻轻活动肩颈',
    steps: [
      '站起来，双脚与肩同宽',
      '将头缓缓向右倾斜',
      '保持5秒，感受左侧拉伸',
      '换向左侧倾斜，保持5秒',
      '双手向上举起伸展',
      '缓缓放下，转动肩膀',
    ],
    color: '#91C5D5',
  },
  {
    id: 'breathe',
    iconKey: 'breathe',
    title: '深呼吸',
    desc: '跟随自己的呼吸',
    steps: [
      '找一个舒适的坐姿',
      '放松双肩，自然吸气',
      '慢慢呼气，不用用力',
      '按自己的节奏再吸气',
      '慢慢呼气，放松下巴',
      '感受身体的起伏',
    ],
    color: '#DBC394',
  },
];

export function getActivityByIndex(idx: number): RestActivity {
  const safe = ((idx % activities.length) + activities.length) % activities.length;
  return activities[safe];
}

export function findActivityById(id: RestActivityId): RestActivity | undefined {
  return activities.find(a => a.id === id);
}
