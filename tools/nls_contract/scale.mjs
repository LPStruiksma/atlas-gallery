// Independent arithmetic check for SceneSearchScaleJourneyTest, no Android or model inputs.
import assert from 'node:assert/strict'
import { performance } from 'node:perf_hooks'

const query = new Float32Array(768)
query[0] = 1
const vector = new Float32Array(768)
function trial() {
  const head = []
  let rows = 0
  for (let item = 0; item < 250000; item++) {
    for (const ms of item < 240000 ? [null] : [1000, 42000]) {
      const target = item === 249999
      vector[0] = target ? (ms === 42000 ? .799 : .79) : item === 0 ? .8 : .6
      vector[1] = target && ms === 42000 ? -.5 : .5
      vector[2] = Math.sqrt(1 - vector[0] ** 2 - vector[1] ** 2)
      let dot = 0, norm = 0
      for (let i = 0; i < vector.length; i++) {
        dot += query[i] * vector[i]
        norm += vector[i] ** 2
      }
      rows++
      const cosine = dot / Math.sqrt(norm)
      if (head.length === 100 && cosine <= head[99].cosine) continue
      head.push({item, ms, cosine, negative: vector[1] / Math.sqrt(norm)})
      head.sort((a, b) => b.cosine - a.cosine)
      if (head.length > 100) head.pop()
    }
  }
  assert.equal(rows, 260000)
  assert.equal(head.length, 100)
  assert.equal(head[0].item, 0)
  assert.equal(head[1].item, 249999)
  const mean = f => head.reduce((sum, h) => sum + f(h), 0) / head.length
  function stats(field) {
    const avg = mean(h => h[field])
    return [avg, Math.sqrt(mean(h => (h[field] - avg) ** 2))]
  }
  const [, spread] = stats('cosine')
  const [avg, sd] = stats('negative')
  const score = h => h.cosine - spread * Math.max(-1, Math.min(1, (h.negative - avg) / sd))
  head.sort((a, b) => score(b) - score(a))
  assert.equal(head[0].item, 249999)
  assert.equal(head[0].ms, 42000)
  assert.equal(head[1].item, 0)
}

const samples = []
let heap = 0
for (let i = 0; i < 20; i++) {
  const start = performance.now()
  trial()
  samples.push(performance.now() - start)
  heap = Math.max(heap, process.memoryUsage().heapUsed)
}
samples.sort((a, b) => a - b)
console.log({hostFixtureOnly: true, n: samples.length, p50Ms: samples[9], p95Ms: samples[18],
  maxEndHeapBytes: heap, maxRssKiB: process.resourceUsage().maxRSS})
