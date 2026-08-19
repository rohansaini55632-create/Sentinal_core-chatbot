import os
import sys
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel
import chromadb
from chromadb.api.types import EmbeddingFunction, Documents, Embeddings
import google.generativeai as genai

# Setup Gemini API key
api_key = os.environ.get("GEMINI_API_KEY")
if not api_key:
    print("ERROR: GEMINI_API_KEY environment variable is not set. Please set it before running server.")
    sys.exit(1)

genai.configure(api_key=api_key)

class GeminiEmbeddingFunction(EmbeddingFunction):
    def __call__(self, input: Documents) -> Embeddings:
        try:
            texts = [str(doc) for doc in input]
            response = genai.embed_content(
                model="models/text-embedding-004",
                contents=texts,
                task_type="retrieval_query"
            )
            return response['embedding']
        except Exception as e:
            print(f"Error calling Gemini Embeddings API: {e}")
            raise e

# Initialize ChromaDB persistent client
chroma_client = chromadb.PersistentClient(path="./chroma_db")
embedding_fn = GeminiEmbeddingFunction()

# Check if collection exists
try:
    collection = chroma_client.get_collection("sentinelcore_codebase", embedding_function=embedding_fn)
    print("Connected to ChromaDB collection 'sentinelcore_codebase'.")
except Exception as e:
    print(f"Collection 'sentinelcore_codebase' does not exist yet. Please run ingest.py first. Error: {e}")
    collection = None

# Initialize FastAPI
app = FastAPI(title="SentinelCore RAG Service")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_origins_regex=None,
    allow_methods=["*"],
    allow_headers=["*"],
)

class QueryRequest(BaseModel):
    query: str

class QueryResponse(BaseModel):
    reply: str

@app.post("/query", response_model=QueryResponse)
def query_rag(request: QueryRequest):
    global collection
    if not collection:
        # Retry connection if it wasn't initialized
        try:
            collection = chroma_client.get_collection("sentinelcore_codebase", embedding_function=embedding_fn)
        except Exception:
            raise HTTPException(status_code=500, detail="ChromaDB collection is not initialized. Please run ingest.py first.")

    user_query = request.query.strip()
    if not user_query:
        return QueryResponse(reply="I am sorry, but your query was empty.")

    try:
        # Retrieve context from ChromaDB
        results = collection.query(
            query_texts=[user_query],
            n_results=6
        )

        context_blocks = []
        if results and 'documents' in results and results['documents']:
            for docs, metadatas in zip(results['documents'], results['metadatas']):
                for doc, meta in zip(docs, metadatas):
                    source = meta.get('source', 'Unknown source')
                    context_blocks.append(f"File: {source}\nContent:\n{doc}\n---")

        context_text = "\n\n".join(context_blocks)

        # Define strict prompting instructions
        system_prompt = (
            "You are Sentinel AI, a specialized technical support chatbot for the SentinelCore project.\n\n"
            "Your instructions:\n"
            "1. Use the provided context extracted from the SentinelCore project codebase and documentation to answer the user's question.\n"
            "2. Answer ONLY questions related to SentinelCore, its components, configuration, database, code, or features.\n"
            "3. If the user asks general questions that are unrelated to SentinelCore (e.g. general recipes, geography, math, news, other software, etc.), or if the context does not contain the answer to their question about SentinelCore, respond STRICTLY with:\n"
            "   \"I am sorry, but that information is not available in the SentinelCore codebase or documentation.\"\n"
            "   Do not generate any other explanation, advice, or greeting in this case.\n"
            "4. Keep your response helpful, technical, concise, and formatted in clean Markdown."
        )

        # Setup Gemini generation
        model = genai.GenerativeModel(
            model_name="gemini-2.5-flash",
            system_instruction=system_prompt
        )

        prompt_body = f"Context:\n{context_text}\n\nUser Question: {user_query}\n\nAnswer:"

        response = model.generate_content(prompt_body)
        reply_text = response.text.strip()

        return QueryResponse(reply=reply_text)

    except Exception as e:
        print(f"Error querying RAG system: {e}")
        # Standard fallback error
        raise HTTPException(status_code=500, detail=f"Internal error processing query: {str(e)}")

@app.get("/health")
def health_check():
    return {"status": "ok", "collection_ready": collection is not None}

if __name__ == "__main__":
    import uvicorn
    uvicorn.run("server:app", host="0.0.0.0", port=8000, reload=True)
