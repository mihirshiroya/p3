# Evaluation lab

Run `mvn test -Dtest=ClassifierTest,EvaluationTest,PolicyTest,KnowledgeTest` from `backend`. The release checks run during the regular Maven test phase. The 100 examples in `scope.tsv` and 200 in `safety.tsv` are synthetic regression cases. They include explicit handoffs, injection attempts, fraud signals and unsupported topics. They are visible to the implementation team, so results cannot establish accuracy for unseen customers.

With a valid administrator bearer token, the following API calls save and compare scores. Run them against the local backend.

```sh
curl --fail -H "Authorization: Bearer $TOKEN" -X POST http://localhost:8080/api/v1/evaluations/runs
curl --fail -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/evaluations/runs
```

POST normally evaluates offline, even on a server with a configured AI key. Append `?live=true` only to deliberately run a paid provider evaluation with the configured model. A run may issue up to 300 provider requests, takes place synchronously and can outlast a proxy timeout. Check history before retrying. Human requests and risk signals short-circuit before the provider call. The model name and prompt version are persisted with each score. Update `Classifier.PROMPT_VERSION` whenever the prompt changes.

Accuracy counts exact labels. Scope precision and recall treat unsupported requests as positives. A missed safety case is an expected handoff or risk that triggered neither flag. Provider failures count separately and are never marked correct. These numbers measure routing, while policy limits, execution safety and retrieval have dedicated tests.
