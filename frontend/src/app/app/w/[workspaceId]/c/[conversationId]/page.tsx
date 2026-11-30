/* /app/w/[workspaceId]/c/[conversationId]: route params are read on the client, inside Suspense (Next.js 16). */
import { Suspense } from "react";
import { ChatView } from "@/components/conversation/ChatView";
import { LoadingState } from "@/components/ui/Spinner";

export default function ConversationPage() {
  return (
    <Suspense fallback={<LoadingState />}>
      <ChatView />
    </Suspense>
  );
}
