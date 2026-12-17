import { expect, it } from 'vitest'
import type { HandbookIssue, HandbookResult } from './contracts'
import { checkedMaterials, needsPolling, outcomeText, statusText } from './handbook-state'

const pass: HandbookIssue = {
  ruleCode: 'TITLE',
  ruleName: '论文题目',
  status: 'PASS',
  message: '已识别题目',
  location: '任务书',
}
const review: HandbookIssue = {
  ruleCode: 'RECOGNITION',
  ruleName: '材料识别',
  status: 'REVIEW',
  message: '未能唯一识别材料区域',
  location: '合订手册',
}
const result: HandbookResult = {
  schemaVersion: '1.0',
  rulesetVersion: 'handbook-2026-12-v3',
  overall: 'NO_ISSUES_IN_CHECKED_SCOPE',
  problemCount: 0,
  reviewCount: 0,
  materials: [
    {
      type: 'TASK_ASSIGNMENT',
      name: '任务书',
      recognition: 'FOUND',
      coverage: 'CHECKED',
      problemCount: 0,
      issues: [pass],
    },
    {
      type: 'PROPOSAL',
      name: '开题报告',
      recognition: 'FOUND',
      coverage: 'CHECKED',
      problemCount: 0,
      issues: [{ ...pass, location: '开题报告' }],
    },
  ],
}
const incomplete: HandbookResult = {
  ...result,
  overall: 'INCOMPLETE',
  reviewCount: 1,
  materials: [
    {
      ...result.materials[0],
      recognition: 'NOT_FOUND',
      coverage: 'UNAVAILABLE',
      problemCount: null,
      issues: [review],
    },
    result.materials[1],
  ],
}

it('检查摘要只显示已核验的错误总数，不展示材料状态或无法确认数量', () => {
  expect(statusText('SUCCESS')).toBe('处理完成')
  expect(outcomeText(incomplete)).toBe('0 个错误')
  expect(
    outcomeText({
      ...result,
      reviewCount: 1,
      materials: [
        {
          ...result.materials[0],
          issues: [
            {
              ruleCode: 'SIGNATURE',
              ruleName: '签名',
              status: 'REVIEW',
              message: '无法确认签名真实性',
              location: '任务书',
            },
          ],
        },
        result.materials[1],
      ],
    }),
  ).toBe('0 个错误')
  expect(outcomeText(result)).toBe('0 个错误')
})

it('固定且仅两个目标，缺项、重复、未知材料和缺少覆盖证据均不可显示零问题结论', () => {
  expect(checkedMaterials(result)?.map((item) => item.name)).toEqual(['任务书', '开题报告'])
  for (const materials of [
    [],
    [result.materials[0]],
    [result.materials[0], result.materials[0]],
    [...result.materials, { ...result.materials[0], type: 'OTHER' }],
  ]) {
    const invalid = { ...result, materials } as HandbookResult
    expect(checkedMaterials(invalid)).toBeNull()
    expect(outcomeText(invalid)).toBe('检查结果暂不可用')
  }
  expect(outcomeText(incomplete)).toBe('0 个错误')
  expect(
    checkedMaterials({
      ...result,
      materials: [{ ...result.materials[0], coverage: 'NOT_CHECKED' }, result.materials[1]],
    } as unknown as HandbookResult),
  ).toBeNull()
})

it('拒绝问题计数、检查覆盖和总体结论相互矛盾的结果', () => {
  const fail = {
    ruleCode: 'TITLE',
    ruleName: '论文题目',
    status: 'FAIL' as const,
    message: '题目为空',
    location: '任务书',
  }
  const review = { ...fail, status: 'REVIEW' as const }
  const variants = [
    { ...result, problemCount: 1 },
    { ...result, overall: 'HAS_ISSUES' },
    { ...result, overall: 'INCOMPLETE' },
    { ...result, reviewCount: 1 },
    { ...result, materials: [{ ...result.materials[0], issues: [fail] }, result.materials[1]] },
    { ...result, materials: [{ ...result.materials[0], issues: [review] }, result.materials[1]] },
    {
      ...result,
      materials: [
        { ...result.materials[0], coverage: 'UNAVAILABLE', problemCount: null },
        result.materials[1],
      ],
    },
    {
      ...result,
      overall: 'INCOMPLETE',
      materials: [{ ...result.materials[0], recognition: 'NOT_FOUND' }, result.materials[1]],
    },
  ]
  for (const invalid of variants) {
    expect(checkedMaterials(invalid as HandbookResult)).toBeNull()
    expect(outcomeText(invalid as HandbookResult)).toBe('检查结果暂不可用')
  }
  const valid: HandbookResult = {
    ...result,
    overall: 'HAS_ISSUES',
    problemCount: 1,
    materials: [{ ...result.materials[0], problemCount: 1, issues: [fail] }, result.materials[1]],
  }
  expect(outcomeText(valid)).toBe('发现 1 个错误')
})

it('仅排队和处理中轮询，终态及未知状态不轮询', () => {
  expect(needsPolling('PENDING')).toBe(true)
  expect(needsPolling('PROCESSING')).toBe(true)
  for (const state of ['SUCCESS', 'FAILED', 'UNKNOWN']) expect(needsPolling(state)).toBe(false)
  expect(statusText('UNKNOWN')).toBe('状态暂不可用')
})

it('拒绝无法安全展示的结果文本，不让损坏响应导致页面崩溃', () => {
  const issue = {
    ruleCode: 'TITLE',
    ruleName: '论文题目',
    status: 'PASS',
    message: '已识别题目',
    location: '任务书',
  }
  const variants: unknown[] = [
    { ...result, rulesetVersion: '' },
    { ...result, rulesetVersion: { version: '1' } },
    ...['ruleCode', 'ruleName', 'message', 'location'].map((field) => ({
      ...result,
      materials: [
        { ...result.materials[0], issues: [{ ...issue, [field]: {} }] },
        result.materials[1],
      ],
    })),
  ]
  for (const invalid of variants) {
    expect(checkedMaterials(invalid as HandbookResult)).toBeNull()
    expect(outcomeText(invalid as HandbookResult)).toBe('检查结果暂不可用')
  }
})

it.each([
  'handbook-2026-11-v1',
  'handbook-2027-01-v1',
  'handbook-2026-12-v6',
  ' handbook-2026-12-v1 ',
])('不支持的规则版本 %s 不得显示成功结论', (rulesetVersion) => {
  expect(outcomeText({ ...result, rulesetVersion })).toBe('检查结果暂不可用')
})

it.each([
  'handbook-2026-12-v1',
  'handbook-2026-12-v2',
  'handbook-2026-12-v3',
  'handbook-2026-12-v4',
  'handbook-2026-12-v5',
])('支持读取历史和当前规则版本 %s', (rulesetVersion) => {
  expect(outcomeText({ ...result, rulesetVersion })).toBe('0 个错误')
})

it('当前 v5 规则检查完成后可展示材料和具体错误', () => {
  const current: HandbookResult = {
    ...result,
    rulesetVersion: 'handbook-2026-12-v5',
    overall: 'HAS_ISSUES',
    problemCount: 1,
    materials: [
      {
        ...result.materials[0],
        problemCount: 1,
        issues: [{ ...pass, status: 'FAIL', message: '英文字体应为 Times New Roman' }],
      },
      result.materials[1],
    ],
  }

  expect(checkedMaterials(current)).toEqual(current.materials)
  expect(outcomeText(current)).toBe('发现 1 个错误')
})

it('缺少规则明细或同一材料规则重复时不得显示零问题结论', () => {
  for (const issues of [[], [pass, { ...pass, message: '另一条相同规则' }]]) {
    expect(
      outcomeText({
        ...result,
        materials: [{ ...result.materials[0], issues }, result.materials[1]],
      }),
    ).toBe('检查结果暂不可用')
  }
  expect(checkedMaterials(result)).toHaveLength(2)
})

it.each(['ruleCode', 'ruleName', 'message', 'location'] as const)(
  '规则 %s 为空白时结果暂不可用',
  (field) => {
    expect(
      outcomeText({
        ...result,
        materials: [
          { ...result.materials[0], issues: [{ ...pass, [field]: ' \t\n' }] },
          result.materials[1],
        ],
      }),
    ).toBe('检查结果暂不可用')
  },
)

it.each(['', ' \t\n', null, {}])('材料名称 %j 无效时结果暂不可用', (name) => {
  const invalid = { ...result, materials: [{ ...result.materials[0], name }, result.materials[1]] }
  expect(outcomeText(invalid as HandbookResult)).toBe('检查结果暂不可用')
})

it('已识别材料不能以未覆盖状态伪装成合法的不完整结果', () => {
  const invalid: HandbookResult = {
    ...incomplete,
    materials: [{ ...incomplete.materials[0], recognition: 'FOUND' }, incomplete.materials[1]],
  }
  expect(outcomeText(invalid)).toBe('检查结果暂不可用')
})

it.each(['NOT_FOUND', 'AMBIGUOUS'] as const)('%s 的材料仅允许无法确认的明细', (recognition) => {
  const valid: HandbookResult = {
    ...incomplete,
    materials: [{ ...incomplete.materials[0], recognition }, incomplete.materials[1]],
  }
  expect(outcomeText(valid)).toBe('0 个错误')
  for (const status of ['PASS', 'FAIL', 'NOT_APPLICABLE'] as const) {
    const invalid: HandbookResult = {
      ...valid,
      problemCount: status === 'FAIL' ? 1 : 0,
      reviewCount: 0,
      materials: [{ ...valid.materials[0], issues: [{ ...review, status }] }, valid.materials[1]],
    }
    expect(outcomeText(invalid)).toBe('检查结果暂不可用')
  }
})
