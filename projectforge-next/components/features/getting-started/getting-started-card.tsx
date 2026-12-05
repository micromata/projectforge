"use client";

import Link from "next/link";
import { useTranslations } from "next-intl";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useLocale } from "@/i18n/locale-provider";
import {
  dismissGettingStarted,
  type GettingStartedStatus,
} from "@/lib/rs/getting-started";
import { quickStartUrl } from "@/lib/user-guide-url";
import { taskWizardHref } from "@/components/shared/tasks/task-routes";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { GettingStartedStep } from "./getting-started-step";
import { GETTING_STARTED_KEY } from "./use-getting-started";

const LINK_CLASS = "text-primary underline-offset-4 hover:underline";

/**
 * The first steps of an administrator on a fresh installation (see GettingStartedRest): the team's accounts, a
 * project by the access wizard, the quick start. Shown on the start page instead of the calendar, until both
 * steps are done or the card is dismissed.
 */
export function GettingStartedCard({
  status,
  onContinue,
}: {
  status: GettingStartedStatus;
  /** Leaves the card for the page the start page forwards to otherwise. */
  onContinue: () => void;
}) {
  const t = useTranslations();
  const { locale } = useLocale();
  const queryClient = useQueryClient();
  const dismiss = useMutation({
    mutationFn: dismissGettingStarted,
    onSuccess: (next) => {
      queryClient.setQueryData(GETTING_STARTED_KEY, next);
      onContinue();
    },
  });
  const done = t("gettingStarted.done");
  return (
    <Card className="mx-auto my-6 w-full max-w-2xl">
      <CardHeader>
        <CardTitle className="text-lg">{t("gettingStarted.title")}</CardTitle>
        <CardDescription>{t("gettingStarted.intro")}</CardDescription>
      </CardHeader>
      <CardContent>
        <ol className="flex flex-col gap-4">
          <GettingStartedStep
            number={1}
            done={status.usersDone}
            doneLabel={done}
            title={
              <Link href="/user/new" className={LINK_CLASS}>
                {t("gettingStarted.users.title")}
              </Link>
            }
            info={t("gettingStarted.users.info")}
          />
          <GettingStartedStep
            number={2}
            done={status.structureDone}
            doneLabel={done}
            title={
              <Link href={taskWizardHref()} className={LINK_CLASS}>
                {t("gettingStarted.wizard.title")}
              </Link>
            }
            info={t("gettingStarted.wizard.info")}
          />
          <GettingStartedStep
            number={3}
            doneLabel={done}
            title={
              <a
                href={quickStartUrl(locale)}
                target="_blank"
                rel="noreferrer"
                className={LINK_CLASS}
              >
                {t("gettingStarted.quickStart.title")}
              </a>
            }
            info={t("gettingStarted.quickStart.info")}
          />
        </ol>
      </CardContent>
      <CardFooter className="flex flex-wrap gap-2">
        <Button variant="outline" onClick={onContinue}>
          {t("gettingStarted.continue")}
        </Button>
        <Button
          variant="ghost"
          disabled={dismiss.isPending}
          onClick={() => dismiss.mutate()}
        >
          {t("gettingStarted.dismiss")}
        </Button>
      </CardFooter>
    </Card>
  );
}
