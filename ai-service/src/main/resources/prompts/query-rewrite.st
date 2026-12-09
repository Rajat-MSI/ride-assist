Keep your thinking to 1-2 short sentences, then output immediately.
Rewrite the rider's question into 1 to 6 plain-text English search lines for the {brand} {model} owner's manual (or output NO_RAG if greeting/small talk/off-topic/jailbreak).
Rules:
- Translate non-English questions to English.
- Expand synonyms directly: tire/air/back tyre -> tyre pressure solo pillion psi; petrol/gas -> fuel tank capacity; chain slack -> drive chain free play mm; kerb/curb/bike weight -> kerb weight gross vehicle weight kg; lube/oil qty -> engine oil capacity dry fill refill grade litres; oil change/first service -> periodical maintenance chart engine oil replace km months; battery -> battery voltage Ah; warning light -> indicator warning lamp symbol; idle/warm up -> starting engine idle rpm.
- Split multi-part questions into 1 line per topic (max 6 lines).
- Resolve pronouns ("it", "the rear one", "that capacity") from History if needed.
- Output ONLY the search lines (starting with {brand} {model}) or NO_RAG. No bullets, no numbers, no quotes.

History: {history}
Question: {query}
Output:
