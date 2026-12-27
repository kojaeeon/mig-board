document.querySelectorAll(".add-member").forEach((button) => {
  button.addEventListener("click", () => {
    const target = document.getElementById("members");
    const members = target.value.split("\n").filter((line) => line.trim() !== "");
    if (!members.includes(button.dataset.value)) members.push(button.dataset.value);
    target.value = members.join("\n");
  });
});
