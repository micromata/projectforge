"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { AttachmentViewButton } from "@/components/shared/attachments/attachment-view-button";
import { AttachmentViewer } from "@/components/shared/attachments/attachment-viewer";
import { attachmentDownloadUrl, type Attachment } from "@/lib/rs/attachments";

/**
 * The stored invoice PDF in [InvoicePdfField]: its name, which is the download, and the eye beside it, which shows
 * it in AttachmentViewer, as on an attachment row. It is an attachment of the invoice, so both go through
 * `AttachmentsServicesRest` like the rows of the attachment section.
 */
export function InvoicePdfFile({
  invoiceId,
  file,
  title,
}: {
  invoiceId: number;
  file: Attachment;
  /** The name of the field, which the link and the eye are named after (see below). */
  title: string;
}) {
  const t = useTranslations();
  const [viewing, setViewing] = useState(false);
  return (
    <>
      {/* The name is the download, as it is on an attachment row: a plain link, because the answer is the file
          itself and the browser has to handle it (see attachmentDownloadUrl). */}
      <a
        href={attachmentDownloadUrl({
          entity: "outgoingInvoice",
          id: invoiceId,
          fileId: file.fileId,
        })}
        // Named after the field, not after the file: the attachment list below shows this very file as well,
        // and two links of the same name would answer to one another (see AttachmentRow).
        aria-label={`${t("download._")}: ${title}`}
        className="text-sm hover:underline"
      >
        {`${file.name} (${file.sizeHumanReadable})`}
      </a>
      <AttachmentViewButton
        attachment={file}
        label={title}
        onView={() => setViewing(true)}
      />
      <AttachmentViewer
        files={[file]}
        index={viewing ? 0 : null}
        entity="outgoingInvoice"
        id={invoiceId}
        onIndexChange={() => {}}
        onClose={() => setViewing(false)}
      />
    </>
  );
}
