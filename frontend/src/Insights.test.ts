import {expect,test} from 'vitest'
import {risk} from './Insights'
import type {Ticket} from './Queue'

const time=(minutes:number)=>new Date(minutes*60000).toISOString()
test('SLA pressure advances at 15m, 5m and overdue boundaries',()=>{
  expect([16,15,5,0,-1].map(m=>risk({due:time(60),responseDue:time(m)} as Ticket,0))).toEqual([0,1,2,3,3])
})
test('answered tickets use the remaining resolution deadline',()=>{
  expect(risk({due:time(12),responseDue:time(-2),firstResponseAt:time(-3)} as Ticket,0)).toBe(1)
})
