# Classifier, policy and sources

The default classifier runs locally. Try “Track order 1001”, “Refund INR 500 for order 1002” or “Change address for order 1001 to 50 Hill Road”. Include an order number and currency to keep amounts unambiguous. For a policy question, try “What is the return policy?”

To enable Spring AI, set `RESOLVE_AI_KEY` securely on the backend and restart. `RESOLVE_AI_MODEL` defaults to `gpt-4o-mini`. This sends customer text to OpenAI. Some contact details are masked, but text may still contain personal data. Use synthetic inputs until your data handling review is complete. Remote proposals cannot introduce writes or replace order IDs and amounts. A provider error routes the request to a person.

## Administrator walkthrough

1. Sign in as an administrator. Upload [sample.txt](sample.txt) under documents. The sample describes a fictional store and does not change any tool permissions.
2. Ask “What is the return policy?” as a customer. Check the reply for a citation to section 1. Delete the sample to remove its chunks.
3. Use UTF-8 plain text files ending in `.txt` with at most 256 KiB and 1,000 chunks. Separate short, self-contained topics with blank lines. Only publish customer-safe content. The top matching passage is quoted verbatim. Low overlap returns no answer.
4. Change limits in the policy editor. Saving creates a new version. A stale version returns 409, so reload and review before saving again. The registry can disable a capability or request more fields. Core tool requirements remain mandatory.

Search uses normalized word features hashed into 512 dimensions. PostgreSQL uses the pgvector inner-product operator. The H2 demo computes similarity locally. This method works best for shared vocabulary and can miss paraphrases.
