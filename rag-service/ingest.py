import os
import sys
import glob
import chromadb
from chromadb.api.types import EmbeddingFunction, Documents, Embeddings
import google.generativeai as genai

# Setup Gemini API key
api_key = os.environ.get("GEMINI_API_KEY")
if not api_key:
    print("ERROR: GEMINI_API_KEY environment variable is not set. Please set it before running ingestion.")
    sys.exit(1)

genai.configure(api_key=api_key)

class GeminiEmbeddingFunction(EmbeddingFunction):
    def __call__(self, input: Documents) -> Embeddings:
        try:
            # The API allows batch embedding.
            # Convert documents to list of strings
            texts = [str(doc) for doc in input]
            response = genai.embed_content(
                model="models/text-embedding-004",
                contents=texts,
                task_type="retrieval_document"
            )
            return response['embedding']
        except Exception as e:
            print(f"Error calling Gemini Embeddings API: {e}")
            raise e

def chunk_text(text, chunk_size=800, overlap=100):
    chunks = []
    if not text:
        return chunks
    start = 0
    while start < len(text):
        end = min(start + chunk_size, len(text))
        chunks.append(text[start:end])
        if end == len(text):
            break
        start += chunk_size - overlap
    return chunks

def index_codebase():
    # Setup ChromaDB persistent client
    chroma_client = chromadb.PersistentClient(path="./chroma_db")
    
    # Create or recreate collection
    embedding_fn = GeminiEmbeddingFunction()
    
    # Delete collection if it exists to refresh database
    try:
        chroma_client.delete_collection("sentinelcore_codebase")
        print("Removed existing ChromaDB collection.")
    except Exception:
        pass
        
    collection = chroma_client.create_collection(
        name="sentinelcore_codebase",
        embedding_function=embedding_fn
    )

    # Scannable extensions
    target_extensions = [
        "../src/**/*.java",
        "../src/**/*.jsx",
        "../src/**/*.js",
        "../src/**/*.css",
        "../src/**/*.html",
        "../pom.xml",
        "../package.json",
        "../application.yml",
        "../README.md"
    ]

    files_indexed = 0
    chunks_added = 0

    print("Starting codebase indexing...")
    
    for pattern in target_extensions:
        # Use glob to find all matching files recursively
        for filepath in glob.glob(pattern, recursive=True):
            if os.path.isdir(filepath):
                continue
            
            # Normalize path
            filepath = os.path.abspath(filepath)
            rel_path = os.path.relpath(filepath, start=os.path.dirname(os.getcwd()))
            
            # Skip build files, node_modules, .idea, etc.
            if "node_modules" in rel_path or "target" in rel_path or ".idea" in rel_path or "chroma_db" in rel_path:
                continue

            try:
                with open(filepath, "r", encoding="utf-8", errors="ignore") as f:
                    content = f.read()
                
                if not content.strip():
                    continue

                # Generate chunks
                chunks = chunk_text(content)
                
                ids = []
                documents = []
                metadatas = []
                
                for idx, chunk in enumerate(chunks):
                    chunk_id = f"{rel_path}_chunk_{idx}"
                    ids.append(chunk_id)
                    documents.append(chunk)
                    metadatas.append({
                        "source": rel_path,
                        "filename": os.path.basename(filepath),
                        "chunk_index": idx
                    })
                
                if ids:
                    collection.add(
                        ids=ids,
                        documents=documents,
                        metadatas=metadatas
                    )
                    chunks_added += len(ids)
                    files_indexed += 1
                    print(f"Indexed: {rel_path} ({len(ids)} chunks)")
            except Exception as e:
                print(f"Failed to read/index {rel_path}: {e}")

    print(f"\nIndexing Complete! Successfully processed {files_indexed} files into {chunks_added} chunks.")

if __name__ == "__main__":
    index_codebase()
