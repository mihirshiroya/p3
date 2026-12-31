# ResolveAI workspace

The supplied visual reference informed the narrow navigation rail, compact typography, two-column queue, segmented timing bars and three reporting cards. The interface uses CSS variables in frontend/src/style.css. Blue marks actions. Lime, orange and red indicate increasing urgency alongside written labels.

## Workflows

- Press Ctrl+K or ⌘K to open quick search. Enter opens the first result. Staff can also search tickets from any page.
- Overview shows the live queue with its latest conversation. Inbox gives the thread more room. The priority control switches to the next SLA deadline. Select an SLA segment or its label to isolate that group. The Late tab includes historical first-response breaches even after a reply.
- From Orders, select Ask about this order to start an editable draft. Customers must still send it themselves.
- Metrics exports aggregate values as CSV. No customer messages or email addresses are exported.

## Reading the charts

Decision counts, average first response and CSAT come from the all-time summary. Decision volume compares 24 hourly buckets, including the current partial hour, with the preceding 24 buckets. The handoff chart groups the recent buckets into six-hour intervals. The service reads the existing audit timestamps as UTC. Keep the database session time zone in UTC. SLA pressure uses open cases only. The active deadline is the earlier of resolution and the unanswered response target. Watch starts at 15 minutes remaining and At risk starts at five minutes.

## Research

[Chatwoot's feature overview](https://github.com/chatwoot/chatwoot#readme) describes a command bar, custom views, filters and downloadable reports. These informed quick search, assignment and approval views, deadline sorting and the CSV export here. Another candidate is [snoozing until the next reply](https://github.com/chatwoot/chatwoot/blob/develop/app/javascript/dashboard/i18n/locale/en/conversation.json). That would require persistent wake-up events and an explicit SLA policy so that deferred cases never hide overdue work.
