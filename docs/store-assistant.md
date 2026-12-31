# Luxora shopping assistant

Ask Luxora answers locally using catalog prices, stock and signed-in customers' order records. It does not call an external AI model or incur OpenAI API charges. No API key is required. The assistant cannot change orders, payments or inventory.

Answers use keyword matching and templates, so open-ended questions may receive catalog results instead of a conversational answer. Prices are estimates until checkout.

- GET /api/products/assistant?question=... supports guest product questions.
- POST /api/assistant/chat accepts {"question":"Track order #123"} for signed-in customers.

Questions are limited to 500 characters. Capacity depends on the backend and database.
