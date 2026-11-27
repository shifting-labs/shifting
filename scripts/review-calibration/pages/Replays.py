"""The lab's Replays page: how each model and effort reviewed the same merged pull requests, read from Shifting's replays."""

import sqlite3

import streamlit as st

import dashboard
import replays

NUMBER = st.column_config.NumberColumn(format="%.1f")
WHOLE = st.column_config.NumberColumn(format="%.0f")
MONEY = st.column_config.NumberColumn(format="$%.2f")

dashboard.start_page()
DATABASE = dashboard.arguments()[2]
st.title("Replays")
st.caption("How each model and effort reviewed the same merged pull requests. Start a replay on Shifting's Memory page with the Review model you want to try, "
           "then change the model and replay the same pull request again. Each replay reviews once with repository memory and once without. This page reads "
           "Shifting's database each time it opens.")
try:
    RUNS = replays.runs(DATABASE)
except (OSError, sqlite3.Error, KeyError, TypeError, ValueError) as error:
    st.warning(f"Shifting's replays could not be read: {error}")
    st.stop()
if not RUNS:
    st.info("No replay yet. Start one on Shifting's Memory page, under Replays.")
    st.stop()
NUMBERS = {row["number"]: f"#{row['number']} {row['title']}" for row in RUNS}
PICKED = st.multiselect("Pull requests", list(NUMBERS), default=list(NUMBERS), format_func=NUMBERS.get, key="pulls")
CHOSEN = [row for row in RUNS if row["number"] in PICKED]

st.subheader("By setup")
st.caption("The average finished review of each setup over the pull requests picked above. Setups compare fairly only when each ran the same pull requests. "
           "Investigate is the first turn; check is validation and any evidence follow-ups. A comment counts as raised when a selected finding sits within "
           f"{replays.NEAR_LINES} lines of it, whatever the finding says, unless you marked it otherwise in Shifting, so read the findings before trusting the count.")
st.dataframe(replays.by_setup(CHOSEN), hide_index=True,
             column_config={"minutes": NUMBER, "investigate": NUMBER, "check": NUMBER, "output tokens": WHOLE, "tool calls": WHOLE, "cost": MONEY})

st.subheader("Each pull request")
NUMBER_PICKED = st.selectbox("Pull request", PICKED, format_func=NUMBERS.get, key="pull")
if NUMBER_PICKED is None:
    st.stop()
SHOWN = [row for row in CHOSEN if row["number"] == NUMBER_PICKED]
LABELS = {row["review"]: f"{row['setup']}, memory {'on' if row['memory'] else 'off'}, {dashboard.when(row['startedAt'])}" for row in SHOWN}
ORDER = {key: place for place, key in enumerate(dict.fromkeys(comment["id"] for row in SHOWN for comment in row["comments"]), 1)}
st.dataframe([{"review": LABELS[row["review"]], "state": row["state"].lower(), "minutes": row["minutes"], "investigate": row["investigate"], "check": row["check"],
               "output tokens": row["outputTokens"], "tool calls": row["tools"], "cost": row["cost"], "findings": len(row["findings"]),
               "comments raised": " ".join(str(ORDER[comment["id"]]) for comment in row["comments"] if comment["raised"]) or "none"} for row in SHOWN],
             hide_index=True, column_config={"minutes": NUMBER, "investigate": NUMBER, "check": NUMBER, "cost": MONEY})
st.caption("The maintainers' comments, numbered as the reviews above name them.")
COMMENTS = {comment["id"]: comment for row in SHOWN for comment in row["comments"]}
st.dataframe([{"#": ORDER[key], "where": f"{comment['path'].rsplit('/', 1)[-1]}:{comment['line']}", "comment": " ".join(comment["body"].split())}
              for key, comment in COMMENTS.items()], hide_index=True, column_config={"comment": st.column_config.TextColumn(width="large")})
for row in SHOWN:
    with st.expander(f"{LABELS[row['review']]}: {len(row['findings'])} findings"):
        for finding in row["findings"]:
            st.markdown(f"- {dashboard.plain(finding['title'])}" + (f" ({finding['severity']})" if finding["severity"] else ""))
