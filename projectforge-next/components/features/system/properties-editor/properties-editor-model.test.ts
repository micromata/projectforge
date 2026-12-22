import { describe, expect, it } from "vitest";
import type { PropertyGroup, PropertyParam } from "@/lib/rs/properties-editor";
import {
  buildChanges,
  currentValue,
  filterGroups,
  isMultiline,
  isValidKey,
  newParam,
  withAddedParams,
  type PropertyEdits,
} from "./properties-editor-model";

const param = (
  key: string,
  extra: Partial<PropertyParam> = {}
): PropertyParam => ({
  ...newParam(key),
  known: true,
  ...extra,
});

const groups: PropertyGroup[] = [
  {
    id: "general",
    title: "General",
    expert: false,
    blocks: [
      {
        description: "The external url",
        params: [
          param("projectforge.domain", {
            inFile: true,
            fileValue: "https://pf",
          }),
        ],
      },
      { description: null, params: [param("projectforge.support.mail")] },
    ],
  },
  {
    id: "database",
    title: "Database",
    expert: false,
    blocks: [
      {
        description: null,
        params: [
          param("spring.datasource.password", { secret: true, inFile: true }),
        ],
      },
    ],
  },
];

describe("properties editor model", () => {
  it("shows the edit, else the file value", () => {
    const domain = groups[0].blocks[0].params[0];
    expect(currentValue(domain, undefined)).toBe("https://pf");
    expect(currentValue(domain, { kind: "set", value: "x" })).toBe("x");
    expect(currentValue(domain, { kind: "remove" })).toBeNull();
    expect(currentValue(groups[0].blocks[1].params[0], undefined)).toBeNull();
  });

  it("builds only effective changes", () => {
    const params = groups.flatMap((g) => g.blocks.flatMap((b) => b.params));
    const changes = buildChanges(params, {
      "projectforge.domain": { kind: "set", value: "https://pf" }, // unchanged
      "projectforge.support.mail": { kind: "remove" }, // not in file
      "spring.datasource.password": { kind: "set", value: "secret" },
    });
    expect(changes).toEqual([
      { key: "spring.datasource.password", value: "secret", remove: false },
    ]);
    expect(
      buildChanges(params, { "projectforge.domain": { kind: "remove" } })
    ).toEqual([{ key: "projectforge.domain", remove: true }]);
  });

  it("filters by query, file and modification", () => {
    const byQuery = filterGroups(
      groups,
      { query: "external", onlyInFile: false, onlyModified: false },
      {}
    );
    expect(byQuery.map((g) => g.id)).toEqual(["general"]);
    expect(byQuery[0].blocks).toHaveLength(1);
    const keysFor = (query: string, edits: PropertyEdits = {}) =>
      filterGroups(
        groups,
        { query, onlyInFile: false, onlyModified: false },
        edits
      ).flatMap((g) => g.blocks.flatMap((b) => b.params.map((p) => p.key)));
    expect(keysFor("https://pf")).toEqual(["projectforge.domain"]);
    expect(
      keysFor("help@", {
        "projectforge.support.mail": { kind: "set", value: "help@pf" },
      })
    ).toEqual(["projectforge.support.mail"]);
    expect(
      keysFor("geheim", {
        "spring.datasource.password": { kind: "set", value: "geheim" },
      })
    ).toEqual([]);
    const inFile = filterGroups(
      groups,
      { query: "", onlyInFile: true, onlyModified: false },
      {}
    );
    expect(
      inFile.flatMap((g) => g.blocks.flatMap((b) => b.params.map((p) => p.key)))
    ).toEqual(["projectforge.domain", "spring.datasource.password"]);
    const modified = filterGroups(
      groups,
      { query: "", onlyInFile: false, onlyModified: true },
      { "projectforge.support.mail": { kind: "set", value: "a@b.c" } }
    );
    expect(
      modified.flatMap((g) =>
        g.blocks.flatMap((b) => b.params.map((p) => p.key))
      )
    ).toEqual(["projectforge.support.mail"]);
  });

  it("adds new keys to the group Other", () => {
    const result = withAddedParams(groups, ["my.key"]);
    expect(result.at(-1)?.id).toBe("other");
    expect(result.at(-1)?.blocks[0].params[0].key).toBe("my.key");
    expect(isValidKey("my.key[0].x-y_z")).toBe(true);
    expect(isValidKey("my key")).toBe(false);
    expect(isValidKey(".key")).toBe(false);
  });
});

describe("isMultiline", () => {
  it("is multi-line for a line break in the file value, the default, the example or the edit", () => {
    expect(
      isMultiline(param("a", { fileValue: "one\n\ntwo" }), undefined)
    ).toBe(true);
    expect(
      isMultiline(param("a", { defaultValue: "one\ntwo" }), undefined)
    ).toBe(true);
    expect(isMultiline(param("a", { example: "one\r\ntwo" }), undefined)).toBe(
      true
    );
    expect(isMultiline(param("a"), { kind: "set", value: "one\ntwo" })).toBe(
      true
    );
  });

  it("is single-line otherwise and for secrets", () => {
    expect(
      isMultiline(param("a", { fileValue: "https://pf" }), undefined)
    ).toBe(false);
    expect(isMultiline(param("a"), { kind: "remove" })).toBe(false);
    expect(
      isMultiline(
        param("a", { secret: true, defaultValue: "one\ntwo" }),
        undefined
      )
    ).toBe(false);
  });
});
