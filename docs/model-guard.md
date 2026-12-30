# Classification safeguards

The classifier always checks requests for a person and risk signals locally first. Explicit transfers never require a provider call. Optional Spring AI proposes an intent, order number, amount and sentiment. The application compares proposed identifiers and amounts with the customer message. A discrepancy flags risk and the policy engine routes the case to a person. A provider cannot turn an unsupported request into an order lookup or write.

With a configured AI key, each provider request reserves the UTF-8 byte length of the masked input plus 2,048 tokens for the prompt and structured schema and 192 for the maximum completion. The database stores this conservative estimate per conversation in `model_usage`. This records reservations, not provider billing. The default conversation budget is 32,768. Set `RESOLVE_AI_TOKEN_BUDGET` to change it. Exhausting the budget triggers human routing. Offline classification does not spend it.

The provider has a four-second timeout and no automatic retry. Three consecutive failures open a circuit breaker for 30 seconds on that server. One test request is allowed after cooldown. If it fails, the circuit opens again. The administrator's explicitly requested live evaluation also observes provider health but is outside the customer conversation budget.
